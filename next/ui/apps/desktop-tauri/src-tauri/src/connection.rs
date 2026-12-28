// Desktop-only trusted endpoint profiles and constrained Service transport.
// Credentials never leave Rust. Config stores names/origins/active ID only.
use base64::{engine::general_purpose::STANDARD, Engine};
use reqwest::{
    header::{HeaderMap, HeaderName, HeaderValue},
    Method, Url,
};
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use sha2::{Digest, Sha256};
use std::{
    collections::{HashMap, VecDeque},
    fs,
    io::Write,
    path::{Path, PathBuf},
    sync::{Arc, Mutex},
    time::Duration,
};
use tauri::{ipc::Channel, AppHandle, State, WebviewWindow};
use tokio::sync::Notify;

const LOCAL: &str = "http://127.0.0.1:18990";
const MAX_PROFILES: usize = 20;
const MAX_REQUEST: usize = 32 * 1024 * 1024;
const MAX_RESPONSE: usize = 64 * 1024 * 1024;
const MAX_CONCURRENT: usize = 32;
const MAX_CONFIG: u64 = 64 * 1024;
const KEYRING_SERVICE: &str = "com.fangxuele.wepush.next.tauri";
const CONFIG: &str = "service-connections.json";

#[derive(Clone, Debug, Deserialize, Serialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
struct Profile {
    id: String,
    name: String,
    origin: String,
}
impl Profile {
    fn local() -> Self {
        Self {
            id: "local".into(),
            name: "本机 Service".into(),
            origin: LOCAL.into(),
        }
    }
    fn remote(name: &str, origin: &str) -> Result<Self, String> {
        let name = name.trim();
        if name.is_empty() || name.chars().count() > 80 || name.chars().any(char::is_control) {
            return Err("连接名称必须为 1–80 个字符".into());
        }
        let origin = remote_origin(origin)?;
        Ok(Self {
            id: profile_id(&origin),
            name: name.into(),
            origin,
        })
    }
}

fn remote_origin(raw: &str) -> Result<String, String> {
    if raw.len() > 2048 || raw.chars().any(char::is_control) || raw.contains('\\') {
        return Err("远端 Service 必须是完整 HTTPS 源站地址".into());
    }
    let parsed = Url::parse(raw.trim()).map_err(|_| "无效 Service 地址")?;
    if parsed.scheme() != "https"
        || parsed.host_str().is_none()
        || !parsed.username().is_empty()
        || parsed.password().is_some()
        || parsed.query().is_some()
        || parsed.fragment().is_some()
        || parsed.path() != "/"
    {
        return Err("远端 Service 仅支持 HTTPS 源站（不含路径、查询、用户名或密码）".into());
    }
    Ok(parsed.origin().ascii_serialization())
}
fn profile_id(origin: &str) -> String {
    format!("remote-{}", hex::encode(Sha256::digest(origin.as_bytes())))
}

#[derive(Clone, Debug, Deserialize, Serialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
struct Configuration {
    active_id: String,
    profiles: Vec<Profile>,
}
impl Default for Configuration {
    fn default() -> Self {
        Self {
            active_id: "local".into(),
            profiles: vec![Profile::local()],
        }
    }
}
impl Configuration {
    fn validate(&self) -> Result<(), String> {
        if self.profiles.is_empty()
            || self.profiles.len() > MAX_PROFILES
            || self.profiles[0].id != "local"
            || self.profiles[0].origin != LOCAL
            || self.profiles.iter().filter(|p| p.id == "local").count() != 1
            || !self.profiles.iter().any(|p| p.id == self.active_id)
        {
            return Err("连接配置无效".into());
        }
        let mut ids = std::collections::HashSet::new();
        for p in &self.profiles {
            if !ids.insert(&p.id)
                || p.id != "local"
                    && (Profile::remote(&p.name, &p.origin)?.id != p.id
                        || remote_origin(&p.origin)? != p.origin)
            {
                return Err("连接配置包含重复或不匹配的源站".into());
            }
        }
        Ok(())
    }
    fn active(&self) -> &Profile {
        self.profiles
            .iter()
            .find(|p| p.id == self.active_id)
            .expect("validated active profile")
    }
}
fn read_configuration(path: &Path) -> Result<Configuration, String> {
    match fs::symlink_metadata(path) {
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => Ok(Configuration::default()),
        Ok(m) if m.is_file() && m.len() <= MAX_CONFIG => {
            let bytes = fs::read(path).map_err(|_| "无法读取连接配置")?;
            let value: Configuration =
                serde_json::from_slice(&bytes).map_err(|_| "连接配置损坏")?;
            value.validate()?;
            Ok(value)
        }
        _ => Err("连接配置不安全或无法读取".into()),
    }
}
fn persist_configuration(path: &Path, configuration: &Configuration) -> Result<(), String> {
    configuration.validate()?;
    let mut temp = tempfile::NamedTempFile::new_in(path.parent().ok_or("连接目录不可用")?)
        .map_err(|_| "无法保存连接配置")?;
    serde_json::to_writer(&mut temp, configuration).map_err(|_| "无法保存连接配置")?;
    temp.flush().map_err(|_| "无法保存连接配置")?;
    temp.as_file().sync_all().map_err(|_| "无法保存连接配置")?;
    temp.persist(path).map_err(|_| "无法替换连接配置")?;
    Ok(())
}
struct Inner {
    configuration: Configuration,
    revision: String,
    invalid: bool,
    changing: bool,
    cached_token: Option<String>,
    active: HashMap<String, Arc<Notify>>,
    cancelled: VecDeque<String>,
}
pub struct ConnectionManager {
    path: PathBuf,
    edition: String,
    inner: Mutex<Inner>,
    client: reqwest::Client,
    credential_load: tokio::sync::Mutex<()>,
}
impl ConnectionManager {
    pub fn new(directory: &Path, edition: String) -> Result<Self, String> {
        let path = directory.join(CONFIG);
        let (configuration, invalid) = match read_configuration(&path) {
            Ok(value) => (value, false),
            Err(_) => (Configuration::default(), true),
        };
        let client = reqwest::Client::builder()
            .redirect(reqwest::redirect::Policy::none())
            .no_proxy()
            .connect_timeout(Duration::from_secs(8))
            .timeout(Duration::from_secs(300))
            .build()
            .map_err(|_| "无法初始化安全 Service 传输")?;
        Ok(Self {
            path,
            edition,
            inner: Mutex::new(Inner {
                configuration,
                invalid,
                changing: false,
                cached_token: None,
                revision: uuid::Uuid::new_v4().to_string(),
                active: HashMap::new(),
                cancelled: VecDeque::new(),
            }),
            client,
            credential_load: tokio::sync::Mutex::new(()),
        })
    }
    pub fn local(&self) -> bool {
        self.inner
            .lock()
            .map(|i| !i.invalid && !i.changing && i.configuration.active_id == "local")
            .unwrap_or(false)
    }
    fn state(&self) -> Result<Value, String> {
        let inner = self.inner.lock().map_err(|_| "连接状态不可用")?;
        let profiles=inner.configuration.profiles.iter().map(|p|json!({"id":p.id,"name":p.name,"origin":p.origin,"hasToken":marker(&self.path,p).is_file()})).collect::<Vec<_>>();
        Ok(
            json!({"profiles":profiles,"activeId":inner.configuration.active_id,"revision":inner.revision,"edition":self.edition,"blocked":inner.invalid}),
        )
    }
    fn update_config(
        &self,
        revision: &str,
        modify: impl FnOnce(&mut Configuration) -> Result<(), String>,
        rotate: bool,
    ) -> Result<(), String> {
        let mut i = self.inner.lock().map_err(|_| "连接状态不可用")?;
        if i.revision != revision || i.invalid || i.changing {
            return Err("连接状态已变化，请重新打开设置".into());
        }
        let mut next = i.configuration.clone();
        modify(&mut next)?;
        persist_configuration(&self.path, &next)?;
        i.configuration = next;
        if rotate {
            Self::rotate(&mut i);
        }
        Ok(())
    }
    fn rotate(i: &mut Inner) {
        i.revision = uuid::Uuid::new_v4().to_string();
        i.cached_token = None;
        for cancellation in i.active.values() {
            cancellation.notify_one();
        }
    }
    fn reset(&self, revision: &str) -> Result<(), String> {
        let mut i = self.inner.lock().map_err(|_| "连接状态不可用")?;
        if !i.invalid || i.revision != revision {
            return Err("仅损坏的连接配置可重置".into());
        }
        // Preserve even malformed original bytes for manual recovery; never
        // silently discard credential records or overwrite their origin.
        if self.path.exists() {
            let preserved = self
                .path
                .with_file_name(format!("{CONFIG}.invalid-{}", uuid::Uuid::new_v4()));
            fs::rename(&self.path, preserved).map_err(|_| "无法保留原连接配置")?;
        }
        let next = Configuration::default();
        persist_configuration(&self.path, &next)?;
        i.configuration = next;
        i.invalid = false;
        Self::rotate(&mut i);
        Ok(())
    }
    fn profile(&self, revision: &str, id: &str) -> Result<Profile, String> {
        let i = self.inner.lock().map_err(|_| "连接状态不可用")?;
        if i.invalid || i.changing || i.revision != revision {
            return Err("连接状态已变化".into());
        }
        i.configuration
            .profiles
            .iter()
            .find(|p| p.id == id)
            .cloned()
            .ok_or("连接不存在".into())
    }
    fn begin_credential_change(&self, revision: &str) -> Result<(), String> {
        let mut i = self.inner.lock().map_err(|_| "连接状态不可用")?;
        if i.invalid || i.changing || i.revision != revision {
            return Err("连接状态已变化".into());
        }
        i.changing = true;
        i.cached_token = None;
        for cancellation in i.active.values() {
            cancellation.notify_one();
        }
        Ok(())
    }
    fn finish_credential_change(&self, success: bool) -> Result<(), String> {
        let mut i = self.inner.lock().map_err(|_| "连接状态不可用")?;
        if success {
            Self::rotate(&mut i);
        }
        i.changing = false;
        Ok(())
    }
    fn selected(&self, revision: &str) -> Result<Profile, String> {
        let i = self.inner.lock().map_err(|_| "连接状态不可用")?;
        if i.invalid || i.changing || i.revision != revision {
            return Err("Service 连接已切换或配置损坏，请重新打开页面".into());
        }
        Ok(i.configuration.active().clone())
    }
    async fn token(
        &self,
        app: AppHandle,
        profile: Profile,
        revision: &str,
    ) -> Result<String, String> {
        // One vault read per active connection revision; never export to JS.
        // A failed or locked vault is not cached as an empty credential.
        let _load = self.credential_load.lock().await;
        {
            let i = self.inner.lock().map_err(|_| "连接状态不可用")?;
            if i.invalid
                || i.changing
                || i.revision != revision
                || i.configuration.active_id != profile.id
            {
                return Err("连接已变化".into());
            }
            if let Some(token) = &i.cached_token {
                return Ok(token.clone());
            }
        }
        let path = self.path.clone();
        let token = tauri::async_runtime::spawn_blocking(move || load_token(&app, &path, &profile))
            .await
            .map_err(|_| "凭据任务失败")??;
        let mut i = self.inner.lock().map_err(|_| "连接状态不可用")?;
        if i.invalid || i.changing || i.revision != revision {
            return Err("连接已变化".into());
        }
        i.cached_token = Some(token.clone());
        Ok(token)
    }
    fn start(&self, revision: &str, request_id: &str) -> Result<(Profile, Arc<Notify>), String> {
        let mut i = self.inner.lock().map_err(|_| "连接状态不可用")?;
        if i.invalid || i.changing || i.revision != revision {
            return Err("Service 连接已切换，已取消旧页面请求".into());
        }
        if uuid::Uuid::parse_str(request_id).is_err()
            || i.active.contains_key(request_id)
            || i.active.len() >= MAX_CONCURRENT
        {
            return Err("请求 ID 无效或同时请求过多".into());
        }
        if i.cancelled.contains(&request_id.to_owned()) {
            return Err("请求已取消".into());
        }
        let cancellation = Arc::new(Notify::new());
        i.active.insert(request_id.into(), cancellation.clone());
        Ok((i.configuration.active().clone(), cancellation))
    }
    fn finish(&self, request_id: &str) {
        if let Ok(mut i) = self.inner.lock() {
            i.active.remove(request_id);
        }
    }
    fn cancel(&self, request_id: &str) {
        if uuid::Uuid::parse_str(request_id).is_err() {
            return;
        }
        if let Ok(mut i) = self.inner.lock() {
            if let Some(cancellation) = i.active.get(request_id) {
                cancellation.notify_one();
            } else {
                if i.cancelled.len() >= 256 {
                    i.cancelled.pop_front();
                }
                i.cancelled.push_back(request_id.into());
            }
        }
    }
}
fn marker(path: &Path, p: &Profile) -> PathBuf {
    path.with_file_name(if p.id == "local" {
        "token-in-keyring".into()
    } else {
        format!("{}-token-in-keyring", p.id)
    })
}
fn remote_account(directory: &Path, origin: &str) -> String {
    let digest = hex::encode(Sha256::digest(
        format!("{}\n{origin}", directory.to_string_lossy()).as_bytes(),
    ));
    format!("remote-api-token-{digest}")
}
fn remote_entry(app: &AppHandle, p: &Profile) -> Result<keyring::Entry, String> {
    if p.id != profile_id(&p.origin) || remote_origin(&p.origin)? != p.origin {
        return Err("远端凭据源站无效".into());
    }
    let directory = crate::profile_directory(app)?;
    keyring::Entry::new(KEYRING_SERVICE, &remote_account(&directory, &p.origin))
        .map_err(|_| "系统安全存储不支持此连接".into())
}
fn load_token(app: &AppHandle, path: &Path, p: &Profile) -> Result<String, String> {
    if p.id == "local" {
        return crate::native::token_load(app)?
            .as_str()
            .map(str::to_owned)
            .ok_or("无法读取本机凭据".into());
    }
    if !marker(path, p).is_file() {
        return Ok(String::new());
    }
    match remote_entry(app, p)?.get_password() {
        Ok(v) => Ok(v),
        Err(keyring::Error::NoEntry) => Err("远端 Token 不存在，请重新输入".into()),
        Err(_) => Err("系统安全存储不可用，请解锁后重试".into()),
    }
}
fn validate_token(token: &str) -> Result<(), String> {
    if token.len() > 8192
        || token.chars().any(char::is_control)
        || (!token.is_empty() && HeaderValue::from_str(token).is_err())
    {
        return Err("无效 API Token".into());
    }
    Ok(())
}
fn store_token(app: &AppHandle, path: &Path, p: &Profile, token: &str) -> Result<(), String> {
    validate_token(token)?;
    if p.id == "local" {
        crate::native::token_save(app, token)?;
        return Ok(());
    }
    let marker = marker(path, p);
    if token.is_empty() {
        if marker.is_file() {
            match remote_entry(app, p)?.delete_credential() {
                Ok(()) | Err(keyring::Error::NoEntry) => {}
                Err(_) => return Err("无法清除系统安全存储 Token".into()),
            }
            fs::remove_file(marker).map_err(|_| "无法清除凭据标记")?;
        }
    } else {
        crate::native::persist_token(&marker, &remote_entry(app, p)?, token)?;
    }
    Ok(())
}
fn arg<'a>(args: &'a Value, name: &str) -> Result<&'a str, String> {
    args.get(name)
        .and_then(Value::as_str)
        .ok_or_else(|| format!("缺少参数：{name}"))
}
pub async fn dispatch(
    app: &AppHandle,
    manager: &ConnectionManager,
    action: &str,
    args: Value,
) -> Result<Value, String> {
    if action == "state" {
        return manager.state();
    }
    let revision = arg(&args, "revision")?;
    match action {
        "reset" => {
            let copy = app.clone();
            if !tauri::async_runtime::spawn_blocking(move || {
                crate::native::confirm(
                    &copy,
                    "重置损坏的连接配置",
                    "保留原配置备份并恢复本机连接。不会删除系统凭据。",
                )
            })
            .await
            .map_err(|_| "确认失败")?
            {
                return manager.state();
            }
            manager.reset(revision)?;
        }
        "add" => {
            let profile = Profile::remote(arg(&args, "name")?, arg(&args, "origin")?)?;
            let copy = app.clone();
            let detail = format!(
                "信任 Service 源站 {}？仅允许通过 WebPKI TLS 证书校验的 HTTPS API 请求。",
                profile.origin
            );
            if !tauri::async_runtime::spawn_blocking(move || {
                crate::native::confirm(&copy, "信任远端 Service", &detail)
            })
            .await
            .map_err(|_| "确认失败")?
            {
                return manager.state();
            }
            manager.update_config(
                revision,
                |c| {
                    if let Some(existing) = c.profiles.iter_mut().find(|p| p.id == profile.id) {
                        existing.name = profile.name;
                    } else {
                        if c.profiles.len() >= MAX_PROFILES {
                            return Err("连接数量已达上限".into());
                        }
                        c.profiles.push(profile);
                    }
                    Ok(())
                },
                false,
            )?;
        }
        "activate" => {
            let id = arg(&args, "id")?.to_owned();
            let profile = manager.profile(revision, &id)?;
            let candidate = args
                .get("token")
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|value| !value.is_empty())
                .map(str::to_owned);
            // An unavailable remote or wrong token never changes the active
            // connection. Switching to local without a candidate remains
            // possible when its owned backend hasn't been started yet.
            if profile.id != "local" || candidate.is_some() {
                let token = if let Some(value) = candidate.clone() {
                    value
                } else {
                    let copy = app.clone();
                    let path = manager.path.clone();
                    let p = profile.clone();
                    tauri::async_runtime::spawn_blocking(move || load_token(&copy, &path, &p))
                        .await
                        .map_err(|_| "凭据任务失败")??
                };
                probe(&manager.client, &profile, &token).await?;
            }
            if let Some(token) = candidate {
                let copy = app.clone();
                let path = manager.path.clone();
                let p = profile.clone();
                // Candidate belongs to the already trusted target origin, never
                // replaces credentials of the previous active connection.
                if profile.id == manager.selected(revision)?.id {
                    return Err("请使用当前连接的 Token 保存功能".into());
                }
                tauri::async_runtime::spawn_blocking(move || store_token(&copy, &path, &p, &token))
                    .await
                    .map_err(|_| "凭据任务失败")??;
            }
            manager.update_config(
                revision,
                |c| {
                    c.active_id = id;
                    Ok(())
                },
                true,
            )?;
        }
        "setToken" => {
            let profile = manager.selected(revision)?;
            let token = arg(&args, "token")?.trim().to_owned();
            // Test candidate in memory first. A rejected candidate never touches
            // the credential vault or existing authenticated requests.
            if !token.is_empty() {
                probe(&manager.client, &profile, &token).await?;
            }
            manager.begin_credential_change(revision)?;
            let path = manager.path.clone();
            let copy = app.clone();
            let result = tauri::async_runtime::spawn_blocking(move || {
                store_token(&copy, &path, &profile, &token)
            })
            .await
            .map_err(|_| "凭据任务失败".to_owned())
            .and_then(|result| result);
            manager.finish_credential_change(result.is_ok())?;
            result?;
        }
        "remove" => {
            let id = arg(&args, "id")?.to_owned();
            let profile = {
                let i = manager.inner.lock().map_err(|_| "连接状态不可用")?;
                if i.revision != revision
                    || i.invalid
                    || id == "local"
                    || id == i.configuration.active_id
                {
                    return Err("请先切换到其他连接；不能移除本机连接".into());
                }
                i.configuration
                    .profiles
                    .iter()
                    .find(|p| p.id == id)
                    .cloned()
                    .ok_or("连接不存在")?
            };
            let path = manager.path.clone();
            let copy = app.clone();
            tauri::async_runtime::spawn_blocking(move || store_token(&copy, &path, &profile, ""))
                .await
                .map_err(|_| "凭据任务失败")??;
            manager.update_config(
                revision,
                |c| {
                    c.profiles.retain(|p| p.id != id);
                    Ok(())
                },
                false,
            )?;
        }
        _ => return Err("未知连接操作".into()),
    }
    manager.state()
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct RequestSpec {
    revision: String,
    request_id: String,
    url: String,
    method: String,
    headers: HashMap<String, String>,
    body: Option<String>,
}
#[derive(Serialize)]
#[serde(tag = "kind", rename_all = "camelCase")]
pub enum TransportEvent {
    Start {
        status: u16,
        #[serde(rename = "statusText")]
        status_text: String,
        headers: HashMap<String, String>,
    },
    Chunk {
        data: String,
    },
    End,
}
async fn probe(client: &reqwest::Client, profile: &Profile, token: &str) -> Result<(), String> {
    validate_token(token)?;
    async fn read(
        client: &reqwest::Client,
        profile: &Profile,
        token: &str,
        path: &str,
    ) -> Result<Option<Value>, String> {
        let url = api_destination(profile, &format!("{}{path}", profile.origin))?;
        let mut request = client
            .get(url)
            .header("Accept", "application/json")
            .timeout(Duration::from_secs(8));
        if !token.is_empty() {
            request = request.bearer_auth(token);
        }
        let mut response = request
            .send()
            .await
            .map_err(|_| "Service 连接失败或 TLS 校验未通过")?;
        if response.status() == reqwest::StatusCode::NOT_FOUND {
            return Ok(None);
        }
        if !response.status().is_success() {
            return Err(format!(
                "Service 返回 HTTP {}，请核对地址和 Token，未切换连接或保存凭据。",
                response.status().as_u16()
            ));
        }
        let mut body = Vec::new();
        while let Some(chunk) = response.chunk().await.map_err(|_| "Service 验证响应中断")? {
            if body.len() + chunk.len() > 1024 * 1024 {
                return Err("Service 验证响应超出限制".into());
            }
            body.extend_from_slice(&chunk);
        }
        serde_json::from_slice(&body)
            .map(Some)
            .map_err(|_| "Service 验证响应无法解析".into())
    }
    let info = read(client, profile, token, "/api/v1/system/info")
        .await?
        .ok_or("目标不是 WePush Next Service")?;
    if info["product"] != "WePush Next"
        || !info["version"]
            .as_str()
            .is_some_and(|v| v.starts_with("1.") && v.len() <= 64)
        || !info["mode"].is_string()
    {
        return Err("目标 Service 产品或主版本不兼容，未切换连接或保存凭据".into());
    }
    let workspaces = match read(client, profile, token, "/api/v1/session").await? {
        Some(session) => session
            .get("workspaces")
            .cloned()
            .ok_or("Service 会话响应不兼容")?,
        None => read(client, profile, token, "/api/v1/workspaces")
            .await?
            .ok_or("Service 工作区响应不兼容")?,
    };
    if !workspaces.as_array().is_some_and(|rows| {
        rows.iter()
            .all(|row| row["id"].is_string() && row["name"].is_string())
    }) {
        return Err("Service 工作区信息不兼容，未切换连接或保存凭据".into());
    }
    Ok(())
}
fn api_destination(profile: &Profile, raw: &str) -> Result<Url, String> {
    if raw.len() > 16 * 1024 || raw.chars().any(char::is_control) || raw.contains('\\') {
        return Err("Service API 地址无效".into());
    }
    let target = Url::parse(raw).map_err(|_| "Service API 地址无效")?;
    let path = target.path();
    let lower = path.to_ascii_lowercase();
    if target.origin().ascii_serialization() != profile.origin
        || !target.username().is_empty()
        || target.password().is_some()
        || target.fragment().is_some()
        || !(path.starts_with("/api/v1/") || matches!(path, "/actuator/health" | "/openapi.yaml"))
        || ["%2f", "%5c", "%2e", "%00", "%0a", "%0d", "%25"]
            .iter()
            .any(|item| lower.contains(item))
    {
        return Err("仅允许当前可信 Service 的 API 路径".into());
    }
    Ok(target)
}
fn outgoing_headers(input: &HashMap<String, String>) -> Result<HeaderMap, String> {
    if input.len() > 4 {
        return Err("Service 请求头过多".into());
    }
    let mut result = HeaderMap::new();
    for (key, value) in input {
        let key = key.to_ascii_lowercase();
        if value.len() > 512
            || !matches!(
                key.as_str(),
                "accept" | "content-type" | "idempotency-key" | "last-event-id"
            )
        {
            return Err("Service 请求头不在允许列表".into());
        }
        if key == "content-type"
            && !(matches!(
                value.as_str(),
                "application/json" | "application/octet-stream"
            ) || value.starts_with("multipart/form-data; boundary="))
        {
            return Err("不支持的 Service 请求内容类型".into());
        }
        let name = HeaderName::from_bytes(key.as_bytes()).map_err(|_| "无效 Service 请求头")?;
        let value = HeaderValue::from_str(value).map_err(|_| "无效 Service 请求头")?;
        if result.insert(name, value).is_some() {
            return Err("重复 Service 请求头".into());
        }
    }
    Ok(result)
}
type PreparedRequest = (Url, Method, HeaderMap, Option<Vec<u8>>);
fn validate_request(profile: &Profile, spec: &RequestSpec) -> Result<PreparedRequest, String> {
    let url = api_destination(profile, &spec.url)?;
    if !matches!(
        spec.method.as_str(),
        "GET" | "POST" | "PUT" | "PATCH" | "DELETE"
    ) {
        return Err("不支持的 Service HTTP 方法".into());
    }
    let method = Method::from_bytes(spec.method.as_bytes()).map_err(|_| "无效方法")?;
    if !url.path().starts_with("/api/v1/") && method != Method::GET {
        return Err("该端点仅允许读取".into());
    }
    let headers = outgoing_headers(&spec.headers)?;
    let body = spec
        .body
        .as_ref()
        .map(|encoded| {
            if encoded.len() > MAX_REQUEST.div_ceil(3) * 4 {
                return Err("Service 请求体超出 32 MiB 限制".to_owned());
            }
            let bytes = STANDARD
                .decode(encoded)
                .map_err(|_| "Service 请求体编码无效")?;
            if bytes.len() > MAX_REQUEST {
                return Err("Service 请求体超出 32 MiB 限制".to_owned());
            }
            Ok(bytes)
        })
        .transpose()?;
    if body.is_some() && method == Method::GET {
        return Err("GET 不允许请求体".into());
    }
    Ok((url, method, headers, body))
}
fn incoming_headers(headers: &HeaderMap) -> HashMap<String, String> {
    headers
        .iter()
        .filter_map(|(name, value)| {
            if !matches!(
                name.as_str(),
                "content-type"
                    | "content-disposition"
                    | "content-length"
                    | "etag"
                    | "cache-control"
                    | "last-modified"
                    | "retry-after"
            ) {
                return None;
            }
            value
                .to_str()
                .ok()
                .filter(|s| s.len() <= 1024)
                .map(|v| (name.to_string(), v.to_owned()))
        })
        .collect()
}
async fn exchange(
    manager: &ConnectionManager,
    app: AppHandle,
    profile: Profile,
    spec: &RequestSpec,
    channel: Channel<TransportEvent>,
) -> Result<(), String> {
    let (url, method, headers, body) = validate_request(&profile, spec)?;
    let token = manager.token(app, profile, &spec.revision).await?;
    // A credential may require user interaction; recheck profile revision before
    // constructing the request after that possible delay.
    manager.selected(&spec.revision)?;
    validate_token(&token)?;
    let sse = headers
        .get("accept")
        .is_some_and(|v| v == "text/event-stream");
    let mut request = manager
        .client
        .request(method, url)
        .headers(headers)
        .timeout(Duration::from_secs(if sse { 75 } else { 300 }));
    if !token.is_empty() {
        request = request.bearer_auth(token);
    }
    if let Some(body) = body {
        request = request.body(body);
    }
    let mut response = request.send().await.map_err(|e| {
        if e.is_timeout() {
            "Service 请求超时"
        } else {
            "Service 网络连接或 TLS 校验失败"
        }
    })?;
    if response.status().is_redirection() {
        return Err("拒绝 Service 重定向，请直接配置最终 HTTPS 源站".into());
    }
    if response
        .content_length()
        .is_some_and(|len| len > MAX_RESPONSE as u64)
    {
        return Err("Service 响应超出 64 MiB 限制".into());
    }
    channel
        .send(TransportEvent::Start {
            status: response.status().as_u16(),
            status_text: response.status().canonical_reason().unwrap_or("").into(),
            headers: incoming_headers(response.headers()),
        })
        .map_err(|_| "请求页面已关闭")?;
    let mut total = 0usize;
    loop {
        match response.chunk().await {
            Ok(Some(bytes)) => {
                total = total.saturating_add(bytes.len());
                if total > MAX_RESPONSE {
                    return Err("Service 响应超出 64 MiB 限制".into());
                }
                for chunk in bytes.chunks(64 * 1024) {
                    channel
                        .send(TransportEvent::Chunk {
                            data: STANDARD.encode(chunk),
                        })
                        .map_err(|_| "请求页面已关闭")?;
                }
            }
            Ok(None) => break,
            Err(e) if sse && e.is_timeout() => break, // normal reconnect; renderer keeps Last-Event-ID
            Err(_) => return Err("Service 响应中断，不会自动重试写操作".into()),
        }
    }
    channel
        .send(TransportEvent::End)
        .map_err(|_| "请求页面已关闭")?;
    Ok(())
}
#[tauri::command]
pub async fn desktop_api_request(
    window: WebviewWindow,
    app: AppHandle,
    state: State<'_, crate::DesktopState>,
    spec: RequestSpec,
    channel: Channel<TransportEvent>,
) -> Result<(), String> {
    if window.label() != "main"
        || state
            .shutdown_started
            .load(std::sync::atomic::Ordering::SeqCst)
    {
        return Err("未授权窗口或 Desktop 正在退出".into());
    }
    let manager = &state.connection;
    let (profile, cancellation) = manager.start(&spec.revision, &spec.request_id)?;
    let result = tokio::select! { biased; _=cancellation.notified()=>Err("请求已取消或 Service 连接已切换".into()), result=exchange(manager,app,profile,&spec,channel)=>result };
    manager.finish(&spec.request_id);
    result
}
#[tauri::command]
pub fn desktop_api_cancel(
    window: WebviewWindow,
    state: State<'_, crate::DesktopState>,
    request_id: String,
) -> Result<(), String> {
    if window.label() != "main" {
        return Err("未授权窗口".into());
    }
    state.connection.cancel(&request_id);
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn only_explicit_https_origins_are_remote() {
        assert_eq!(
            remote_origin("https://EXAMPLE.invalid:443/").unwrap(),
            "https://example.invalid"
        );
        for bad in [
            "http://example.invalid",
            "https://u:p@example.invalid",
            "https://example.invalid/path",
            "https://example.invalid/?x=1",
            "https://example.invalid/#a",
            "https://example.invalid\\evil.invalid",
        ] {
            assert!(remote_origin(bad).is_err(), "{bad}");
        }
        assert_ne!(
            profile_id("https://a.invalid"),
            profile_id("https://b.invalid")
        );
    }
    #[test]
    fn api_path_and_headers_do_not_cross_origin() {
        let p = Profile::remote("Test", "https://example.invalid").unwrap();
        assert!(api_destination(&p, "https://example.invalid/api/v1/workspaces?q=abc").is_ok());
        for bad in [
            "https://other.invalid/api/v1/workspaces",
            "https://example.invalid/api/v1/../../secret",
            "https://example.invalid/api/v1/%2fprivate",
            "https://example.invalid/api/v1/%25%32%66private",
            "https://u@example.invalid/api/v1/workspaces",
            "https://example.invalid/actuator/env",
        ] {
            assert!(api_destination(&p, bad).is_err(), "{bad}");
        }
        assert!(outgoing_headers(&HashMap::from([(
            "Authorization".into(),
            "Bearer sample".into()
        )]))
        .is_err());
        assert!(
            outgoing_headers(&HashMap::from([("Host".into(), "other.invalid".into())])).is_err()
        );
        assert!(outgoing_headers(&HashMap::from([
            ("Accept".into(), "text/event-stream".into()),
            ("Last-Event-ID".into(), "12".into())
        ]))
        .is_ok());
    }
    #[test]
    fn credentials_are_isolated_by_os_profile_and_exact_origin() {
        let a = Path::new("/synthetic/path-a");
        let b = Path::new("/synthetic/path-b");
        assert_ne!(
            remote_account(a, "https://fixture.invalid"),
            remote_account(a, "https://fixture.invalid:8443")
        );
        assert_ne!(
            remote_account(a, "https://fixture.invalid"),
            remote_account(b, "https://fixture.invalid")
        );
        assert_ne!(
            remote_account(a, "https://fixture.invalid"),
            remote_account(a, "https://other.invalid")
        );
    }

    fn fixture_server(
        responses: Vec<(&'static str, &'static str, String)>,
    ) -> (Profile, std::thread::JoinHandle<()>) {
        use std::io::{BufRead, BufReader, Write};
        let listener = std::net::TcpListener::bind(("127.0.0.1", 0)).unwrap();
        let origin = format!("http://{}", listener.local_addr().unwrap());
        let worker = std::thread::spawn(move || {
            for (path, status, body) in responses {
                let (mut socket, _) = listener.accept().unwrap();
                socket
                    .set_read_timeout(Some(Duration::from_secs(5)))
                    .unwrap();
                let mut lines = BufReader::new(&mut socket);
                let mut first = String::new();
                lines.read_line(&mut first).unwrap();
                assert!(first.starts_with(&format!("GET {path} ")));
                let mut auth = false;
                loop {
                    let mut line = String::new();
                    if lines.read_line(&mut line).unwrap() == 0 || line == "\r\n" {
                        break;
                    }
                    if line.eq_ignore_ascii_case("authorization: Bearer synthetic-test-token\r\n") {
                        auth = true;
                    }
                }
                assert!(auth, "fixture must receive only the synthetic token");
                drop(lines);
                write!(socket,"HTTP/1.1 {status}\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{body}",body.len()).unwrap();
            }
        });
        (
            Profile {
                id: "local".into(),
                name: "synthetic loopback fixture".into(),
                origin,
            },
            worker,
        )
    }
    #[tokio::test]
    async fn verifies_read_only_candidate_before_profile_mutation() {
        let directory = tempfile::tempdir().unwrap();
        let manager = ConnectionManager::new(directory.path(), "lite".into()).unwrap();
        let before = manager.state().unwrap();
        let (profile, worker) = fixture_server(vec![
            (
                "/api/v1/system/info",
                "200 OK",
                json!({"product":"WePush Next","version":"1.8.0","mode":"standalone"}).to_string(),
            ),
            (
                "/api/v1/session",
                "200 OK",
                json!({"workspaces":[{"id":"ws_fixture","name":"Synthetic"}]}).to_string(),
            ),
        ]);
        probe(&manager.client, &profile, "synthetic-test-token")
            .await
            .unwrap();
        worker.join().unwrap();
        let (bad, worker) = fixture_server(vec![(
            "/api/v1/system/info",
            "401 Unauthorized",
            "{}".into(),
        )]);
        assert!(probe(&manager.client, &bad, "synthetic-test-token")
            .await
            .unwrap_err()
            .contains("401"));
        worker.join().unwrap();
        assert_eq!(manager.state().unwrap(), before);
        assert!(!directory.path().join(CONFIG).exists());
    }

    #[tokio::test]
    async fn native_client_never_follows_redirects_or_forwards_token() {
        use std::io::{BufRead, BufReader, Write};
        let redirect_target = std::net::TcpListener::bind(("127.0.0.1", 0)).unwrap();
        redirect_target.set_nonblocking(true).unwrap();
        let source = std::net::TcpListener::bind(("127.0.0.1", 0)).unwrap();
        let origin = format!("http://{}", source.local_addr().unwrap());
        let target = format!(
            "http://{}/api/v1/system/info",
            redirect_target.local_addr().unwrap()
        );
        let worker = std::thread::spawn(move || {
            let (mut socket, _) = source.accept().unwrap();
            socket
                .set_read_timeout(Some(Duration::from_secs(5)))
                .unwrap();
            let mut lines = BufReader::new(&mut socket);
            loop {
                let mut line = String::new();
                if lines.read_line(&mut line).unwrap() == 0 || line == "\r\n" {
                    break;
                }
            }
            drop(lines);
            write!(socket,"HTTP/1.1 302 Found\r\nLocation: {target}\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").unwrap();
        });
        let directory = tempfile::tempdir().unwrap();
        let manager = ConnectionManager::new(directory.path(), "lite".into()).unwrap();
        let profile = Profile {
            id: "local".into(),
            name: "synthetic".into(),
            origin,
        };
        let error = probe(&manager.client, &profile, "synthetic-test-token")
            .await
            .unwrap_err();
        assert!(error.contains("302"));
        worker.join().unwrap();
        assert_eq!(
            redirect_target.accept().unwrap_err().kind(),
            std::io::ErrorKind::WouldBlock
        );
    }

    #[tokio::test]
    async fn switch_cancels_old_requests_and_never_retargets() {
        let dir = tempfile::tempdir().unwrap();
        let manager = ConnectionManager::new(dir.path(), "lite".into()).unwrap();
        let revision = manager.state().unwrap()["revision"]
            .as_str()
            .unwrap()
            .to_owned();
        let profile = Profile::remote("Synthetic", "https://example.invalid").unwrap();
        let id = profile.id.clone();
        manager
            .update_config(
                &revision,
                |c| {
                    c.profiles.push(profile);
                    Ok(())
                },
                false,
            )
            .unwrap();
        let request = uuid::Uuid::new_v4().to_string();
        let (old, cancel) = manager.start(&revision, &request).unwrap();
        assert_eq!(old.origin, LOCAL);
        manager
            .update_config(
                &revision,
                |c| {
                    c.active_id = id;
                    Ok(())
                },
                true,
            )
            .unwrap();
        tokio::time::timeout(Duration::from_secs(1), cancel.notified())
            .await
            .unwrap();
        assert!(manager
            .start(&revision, &uuid::Uuid::new_v4().to_string())
            .is_err());
        assert_eq!(
            read_configuration(&dir.path().join(CONFIG))
                .unwrap()
                .active()
                .origin,
            "https://example.invalid"
        );
        assert!(!fs::read_to_string(dir.path().join(CONFIG))
            .unwrap()
            .contains("Bearer"));
    }
    #[test]
    fn abort_before_registration_is_fail_closed() {
        let dir = tempfile::tempdir().unwrap();
        let manager = ConnectionManager::new(dir.path(), "full".into()).unwrap();
        let revision = manager.state().unwrap()["revision"]
            .as_str()
            .unwrap()
            .to_owned();
        let id = uuid::Uuid::new_v4().to_string();
        manager.cancel(&id);
        assert!(manager.start(&revision, &id).is_err());
    }
}
