//! Desktop updater: release signatures are independent of OS code signing.
//! No network-provided command, path or public key is ever executed.
use base64::{engine::general_purpose::STANDARD, Engine};
use ed25519_dalek::{Signature, VerifyingKey};
use serde::{Deserialize, Serialize};
#[cfg(test)]
use serde_json::json;
use serde_json::Value;
use sha2::{Digest, Sha256};
use std::{
    fs::{self, File, OpenOptions},
    io::{self, Read, Write},
    path::{Component, Path, PathBuf},
    process::{Command, Stdio},
    sync::{Arc, Mutex},
    time::{Duration, Instant, SystemTime},
};

const BASE: &str = "https://github.com/rememberber/WePush/releases";
const API: &str = "https://api.github.com/repos/rememberber/WePush/releases?per_page=100";
const KEY: &str = "MCowBQYDK2VwAyEAhA5tGnKYYhv1THgZ5P7MnFXbr3z0B1Q0dpwtTPOCyhA=";
const DOMAIN: &[u8] = b"WePush Next release metadata v1\0";
const MAX: u64 = 2 * 1024 * 1024 * 1024;
const MARKER: &str = "wepush-next-package.json";
const CLEAN_PERIOD: Duration = Duration::from_secs(24 * 60 * 60);
const STAGE_RETENTION: Duration = Duration::from_secs(7 * 24 * 60 * 60);
type Result<T> = std::result::Result<T, String>;
fn err(e: impl std::fmt::Display) -> String {
    e.to_string().chars().take(500).collect()
}
fn hash(bytes: &[u8]) -> String {
    format!("{:x}", Sha256::digest(bytes))
}
fn hex(s: &str, length: usize) -> bool {
    s.len() == length
        && s.bytes()
            .all(|b| b.is_ascii_digit() || (b'a'..=b'f').contains(&b))
}
fn version(s: &str) -> Option<[u64; 3]> {
    let mut result = [0; 3];
    let parts: Vec<_> = s.split('.').collect();
    if parts.len() != 3 {
        return None;
    }
    for (i, p) in parts.into_iter().enumerate() {
        if p.is_empty()
            || (p.len() > 1 && p.starts_with('0'))
            || !p.bytes().all(|b| b.is_ascii_digit())
        {
            return None;
        }
        result[i] = p.parse().ok()?;
    }
    Some(result)
}
fn asset_name(v: &str, edition: &str) -> Option<String> {
    version(v)?;
    let suffix = match (std::env::consts::OS, std::env::consts::ARCH) {
        ("macos", "aarch64") => "macos-arm64.zip",
        ("windows", "x86_64") => "windows-x64.zip",
        ("linux", "x86_64") => "linux-x64.tar.gz",
        _ => return None,
    };
    let variant = match edition {
        "full" => "",
        "lite" => "-lite",
        _ => return None,
    };
    Some(format!("wepush-next-desktop-tauri{variant}-{v}-{suffix}"))
}
#[derive(Clone, Debug)]
struct Candidate {
    version: String,
    tag: String,
    notes: String,
    file: Option<String>,
    size: u64,
    digest: Option<String>,
}
fn select(releases: &Value, edition: &str) -> Result<Option<Candidate>> {
    let mut best: Option<Candidate> = None;
    for release in releases.as_array().ok_or("发行服务返回了非法数据")? {
        if release["draft"] != false || release["prerelease"] != false {
            continue;
        }
        let Some(tag) = release["tag_name"].as_str() else {
            continue;
        };
        let Some(v) = tag.strip_prefix("next-v") else {
            continue;
        };
        let Some(n) = version(v) else { continue };
        if best
            .as_ref()
            .and_then(|b| version(&b.version))
            .is_some_and(|b| b >= n)
        {
            continue;
        }
        let name = asset_name(v, edition);
        let assets = release["assets"].as_array();
        let find = |name: &str| -> Option<&Value> {
            let mut items = assets?.iter().filter(|a| a["name"] == name);
            let item = items.next()?;
            if items.next().is_some() {
                None
            } else {
                Some(item)
            }
        };
        let archive = name.as_deref().and_then(find);
        let size = archive.and_then(|a| a["size"].as_u64()).unwrap_or(0);
        let eligible = n >= [1, 7, 0]
            && size > 0
            && size <= MAX
            && archive.is_some()
            && [
                "SHA256SUMS",
                "release-metadata.json",
                "release-metadata.json.sig",
            ]
            .iter()
            .all(|name| find(name).is_some());
        best = Some(Candidate {
            version: v.into(),
            tag: tag.into(),
            notes: release["body"]
                .as_str()
                .unwrap_or("")
                .chars()
                .take(16000)
                .collect(),
            file: if eligible { name } else { None },
            size,
            digest: archive
                .and_then(|a| a["digest"].as_str())
                .map(str::to_owned),
        });
    }
    Ok(best)
}
#[derive(Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
struct Metadata {
    format: String,
    repository: String,
    tag: String,
    commit: String,
    key_id: String,
    checksum_sha256: String,
}
fn verify_metadata(
    metadata: &[u8],
    sig: &[u8],
    checksums: &[u8],
    tag: &str,
    key: &VerifyingKey,
) -> Result<()> {
    if metadata.is_empty()
        || metadata.len() > 8192
        || sig.len() != 64
        || checksums.is_empty()
        || checksums.len() > 256 * 1024
    {
        return Err("发行签名元数据大小无效".into());
    }
    let signature = Signature::from_slice(sig).map_err(err)?;
    let mut input = DOMAIN.to_vec();
    input.extend(metadata);
    key.verify_strict(&input, &signature)
        .map_err(|_| "发行元数据签名校验失败".to_owned())?;
    let parsed: Metadata = serde_json::from_slice(metadata).map_err(err)?;
    let expected = Metadata {
        format: "wepush-next-release-v1".into(),
        repository: "rememberber/WePush".into(),
        tag: tag.into(),
        commit: parsed.commit.clone(),
        key_id: "wepush-next-official-2026".into(),
        checksum_sha256: hash(checksums),
    };
    let mut canonical = serde_json::to_vec(&expected).map_err(err)?;
    canonical.push(b'\n');
    if !hex(&parsed.commit, 40) || canonical != metadata {
        return Err("发行元数据版本或校验清单不匹配".into());
    }
    Ok(())
}
fn pinned_key() -> Result<VerifyingKey> {
    let bytes = STANDARD.decode(KEY).map_err(err)?;
    if bytes.len() != 44
        || bytes[..12]
            != [
                0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00,
            ]
    {
        return Err("发行信任锚无效".into());
    }
    VerifyingKey::from_bytes(bytes[12..].try_into().map_err(err)?).map_err(err)
}
fn checksum(manifest: &[u8], name: &str) -> Result<String> {
    let content = std::str::from_utf8(manifest).map_err(err)?;
    let matches: Vec<_> = content
        .lines()
        .filter_map(|line| {
            let mut parts = line.split_whitespace();
            let digest = parts.next()?.to_ascii_lowercase();
            let path = parts.next()?.trim_start_matches('*');
            if path == name && parts.next().is_none() && hex(&digest, 64) {
                Some(digest)
            } else {
                None
            }
        })
        .collect();
    if matches.len() != 1 {
        return Err("发行校验清单缺失或包含重复文件名".into());
    }
    Ok(matches[0].clone())
}
fn get(url: &str, seconds: u64) -> Result<reqwest::blocking::Response> {
    use reqwest::{redirect::Policy, Url};
    fn trusted(url: &Url) -> bool {
        url.scheme() == "https"
            && url.username().is_empty()
            && url.password().is_none()
            && url.port().is_none()
            && matches!(
                url.host_str(),
                Some(
                    "github.com"
                        | "api.github.com"
                        | "release-assets.githubusercontent.com"
                        | "objects.githubusercontent.com"
                )
            )
    }
    let client = reqwest::blocking::Client::builder()
        .timeout(Duration::from_secs(seconds))
        .user_agent("WePush-Next-Tauri")
        .redirect(Policy::custom(|a| {
            if a.previous().len() >= 6 || !trusted(a.url()) {
                a.error("发行下载重定向不可信")
            } else {
                a.follow()
            }
        }))
        .build()
        .map_err(err)?;
    let url = Url::parse(url).map_err(err)?;
    if !trusted(&url) {
        return Err("发行下载地址不可信".into());
    }
    client
        .get(url)
        .send()
        .map_err(err)?
        .error_for_status()
        .map_err(err)
}
fn bounded(response: impl Read, max: u64) -> Result<Vec<u8>> {
    let mut b = Vec::new();
    response.take(max + 1).read_to_end(&mut b).map_err(err)?;
    if b.len() as u64 > max {
        return Err("发行元数据超出大小限制".into());
    }
    Ok(b)
}
fn regular_file(path: &Path) -> bool {
    fs::symlink_metadata(path).is_ok_and(|m| m.is_file() && !m.file_type().is_symlink())
}
fn secure_dir(path: &Path) -> Result<()> {
    fs::create_dir_all(path).map_err(err)?;
    if !fs::symlink_metadata(path).is_ok_and(|m| m.is_dir() && !m.file_type().is_symlink()) {
        return Err("更新缓存目录不安全".into());
    }
    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        fs::set_permissions(path, fs::Permissions::from_mode(0o700)).map_err(err)?;
    }
    Ok(())
}
fn verify_file(path: &Path, size: u64, digest: &str) -> Result<()> {
    if !regular_file(path) || fs::metadata(path).map_err(err)?.len() != size {
        return Err("更新包大小不符".into());
    }
    let mut f = File::open(path).map_err(err)?;
    let mut h = Sha256::new();
    io::copy(&mut f, &mut h).map_err(err)?;
    if format!("{:x}", h.finalize()) != digest {
        return Err("更新包 SHA-256 校验失败".into());
    }
    Ok(())
}
#[derive(Clone, Serialize, Deserialize, Debug, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
struct Preferences {
    auto_check: bool,
    auto_download: bool,
}
impl Default for Preferences {
    fn default() -> Self {
        Self {
            auto_check: true,
            auto_download: true,
        }
    }
}
impl Preferences {
    fn disabled() -> Self {
        Self {
            auto_check: false,
            auto_download: false,
        }
    }
    fn load(path: &Path) -> (Self, bool) {
        // A new profile opts into verified background downloading. Existing
        // explicit opt-outs survive upgrades; unreadable/invalid files fail closed.
        #[derive(Deserialize, Default)]
        #[serde(default, rename_all = "camelCase")]
        struct Stored {
            auto_check: Option<bool>,
            auto_download: Option<bool>,
        }
        match fs::read(path) {
            Ok(bytes) => match serde_json::from_slice::<Stored>(&bytes) {
                Ok(stored) => {
                    let defaults = Self::default();
                    let auto_check = stored.auto_check.unwrap_or(defaults.auto_check);
                    let auto_download =
                        auto_check && stored.auto_download.unwrap_or(defaults.auto_download);
                    (
                        Self {
                            auto_check,
                            auto_download,
                        },
                        true,
                    )
                }
                Err(_) => (Self::disabled(), true),
            },
            Err(e) if e.kind() == io::ErrorKind::NotFound => (Self::default(), false),
            Err(_) => (Self::disabled(), true),
        }
    }
}
#[derive(Clone, Serialize)]
#[serde(rename_all = "camelCase")]
struct State {
    current_version: String,
    latest_version: Option<String>,
    release_url: Option<String>,
    release_notes: Option<String>,
    status: String,
    preferences: Preferences,
    percent: Option<u64>,
    checked_at: Option<String>,
    message: Option<String>,
    supported: bool,
    file_name: Option<String>,
    install_result: Option<String>,
    preferences_configured: bool,
}
#[derive(Clone)]
struct Archive {
    path: PathBuf,
    digest: String,
    size: u64,
}
struct Inner {
    state: State,
    candidate: Option<Candidate>,
    archive: Option<Archive>,
    last_attempt: Option<Instant>,
    ui_ready: bool,
    last_cleanup: Option<Instant>,
}
#[derive(Clone)]
pub struct UpdateManager {
    root: PathBuf,
    edition: String,
    inner: Arc<Mutex<Inner>>,
}
impl UpdateManager {
    pub fn new(data_dir: PathBuf, version: String) -> Self {
        let edition = installed_target(&version)
            .map(|(_, _, edition)| edition)
            .unwrap_or_default();
        let root = data_dir.join("updates-tauri");
        let (prefs, configured) = Preferences::load(&root.join("preferences.json"));
        let supported = asset_name(&version, &edition).is_some();
        let state = State {
            current_version: version,
            latest_version: None,
            release_url: None,
            release_notes: None,
            status: "idle".into(),
            preferences: prefs,
            percent: None,
            checked_at: None,
            message: None,
            supported,
            file_name: None,
            install_result: fs::read_to_string(root.join("last-install.txt"))
                .ok()
                .map(|s| s.chars().take(1000).collect()),
            preferences_configured: configured,
        };
        let this = Self {
            root,
            edition,
            inner: Arc::new(Mutex::new(Inner {
                state,
                candidate: None,
                archive: None,
                last_attempt: None,
                ui_ready: false,
                last_cleanup: None,
            })),
        };
        let m = this.clone();
        std::thread::spawn(move || loop {
            m.cleanup_if_due();
            let due = {
                let i = m.inner.lock().unwrap();
                i.state.supported
                    && i.state.preferences.auto_check
                    && i.last_attempt
                        .is_none_or(|t| t.elapsed() >= Duration::from_secs(86400))
            };
            if due {
                let _ = m.check();
            }
            std::thread::sleep(Duration::from_secs(60));
        });
        this
    }
    // Same mutex as check/download/prepare_install; never remove an active archive
    // or race a new update. Run only after the real renderer confirms readiness,
    // independently of the user's network update preferences.
    fn cleanup_if_due(&self) {
        let mut i = self.inner.lock().unwrap();
        if !i.ui_ready
            || matches!(
                i.state.status.as_str(),
                "checking" | "downloading" | "installing"
            )
            || i.last_cleanup.is_some_and(|t| t.elapsed() < CLEAN_PERIOD)
        {
            return;
        }
        i.last_cleanup = Some(Instant::now());
        let now = SystemTime::now();
        let current = &i.state.current_version;
        let newest = i.candidate.as_ref().map(|c| c.version.as_str());
        clean_cache(&self.root, current, newest, now);
        if let Ok((target, exe, edition)) = installed_target(current) {
            if edition == self.edition {
                clean_stages(&self.root, &target, &exe, now);
            }
        }
    }
    pub fn state(&self) -> Value {
        let mut i = self.inner.lock().unwrap();
        i.state.install_result = fs::read_to_string(self.root.join("last-install.txt"))
            .ok()
            .map(|s| s.chars().take(1000).collect());
        serde_json::to_value(&i.state).unwrap_or(Value::Null)
    }
    pub fn preferences(&self, value: Value) -> Result<Value> {
        let mut prefs: Preferences = serde_json::from_value(value).map_err(err)?;
        prefs.auto_download &= prefs.auto_check;
        secure_dir(&self.root)?;
        let tmp = self
            .root
            .join(format!("preferences-{}", uuid::Uuid::new_v4()));
        fs::write(&tmp, serde_json::to_vec(&prefs).map_err(err)?).map_err(err)?;
        let dest = self.root.join("preferences.json");
        #[cfg(windows)]
        if dest.exists() {
            fs::remove_file(&dest).map_err(err)?;
        }
        fs::rename(&tmp, dest).map_err(err)?;
        let auto = prefs.auto_check;
        {
            let mut i = self.inner.lock().unwrap();
            i.state.preferences = prefs;
            i.state.preferences_configured = true;
        }
        if auto {
            let m = self.clone();
            std::thread::spawn(move || {
                let _ = m.check();
            });
        }
        Ok(self.state())
    }
    fn fail(&self, problem: String) -> Value {
        let mut i = self.inner.lock().unwrap();
        i.state.status = "error".into();
        i.state.message = Some(problem);
        serde_json::to_value(&i.state).unwrap()
    }
    pub fn check(&self) -> Result<Value> {
        {
            let mut i = self.inner.lock().unwrap();
            if matches!(
                i.state.status.as_str(),
                "checking" | "downloading" | "installing"
            ) {
                return Ok(serde_json::to_value(&i.state).unwrap());
            }
            i.state.status = "checking".into();
            i.state.message = None;
            i.last_attempt = Some(Instant::now());
        }
        let result = (|| -> Result<Candidate> {
            let bytes = bounded(get(API, 20)?, 8 * 1024 * 1024)?;
            select(&serde_json::from_slice(&bytes).map_err(err)?, &self.edition)?
                .ok_or("未找到稳定版 WePush Next".into())
        })();
        let candidate = match result {
            Ok(c) => c,
            Err(e) => return Ok(self.fail(e)),
        };
        let auto = {
            let mut i = self.inner.lock().unwrap();
            let newer = version(&candidate.version) > version(&i.state.current_version);
            i.state.checked_at = Some(chrono::Utc::now().to_rfc3339());
            i.state.latest_version = Some(candidate.version.clone());
            i.state.release_url = Some(format!("{BASE}/tag/{}", candidate.tag));
            i.state.release_notes = Some(candidate.notes.clone());
            i.state.file_name = candidate.file.clone();
            i.state.status = if newer { "available" } else { "current" }.into();
            i.state.percent = None;
            if newer && (candidate.file.is_none() || !i.state.supported) {
                i.state.message = Some(
                    "当前平台或发行包不支持自动安装，或签名/校验清单缺失。请查看发行页。".into(),
                )
            }
            i.candidate = Some(candidate.clone());
            i.archive = None;
            newer
                && i.state.supported
                && candidate.file.is_some()
                && i.state.preferences.auto_download
        };
        if auto {
            self.download()
        } else {
            Ok(self.state())
        }
    }
    pub fn download(&self) -> Result<Value> {
        let candidate = {
            let mut i = self.inner.lock().unwrap();
            if !matches!(i.state.status.as_str(), "available" | "error") || !i.state.supported {
                return Ok(serde_json::to_value(&i.state).unwrap());
            }
            let candidate = i.candidate.clone().ok_or("请先检查新版本")?;
            if candidate.file.is_none()
                || version(&candidate.version) <= version(&i.state.current_version)
            {
                return Ok(serde_json::to_value(&i.state).unwrap());
            }
            i.state.status = "downloading".into();
            i.state.message = None;
            i.state.percent = Some(0);
            candidate
        };
        let result = (|| -> Result<Archive> {
            let name = candidate.file.as_deref().ok_or("发行包不可用")?;
            let base = format!("{BASE}/download/{}/", candidate.tag);
            let sums = bounded(get(&format!("{base}SHA256SUMS"), 20)?, 256 * 1024)?;
            let metadata = bounded(get(&format!("{base}release-metadata.json"), 20)?, 8192)?;
            let signature = bounded(get(&format!("{base}release-metadata.json.sig"), 20)?, 64)?;
            verify_metadata(&metadata, &signature, &sums, &candidate.tag, &pinned_key()?)?;
            let digest = checksum(&sums, name)?;
            if candidate
                .digest
                .as_ref()
                .is_some_and(|d| d != &format!("sha256:{digest}"))
            {
                return Err("GitHub 文件摘要与发行校验清单不一致".into());
            }
            secure_dir(&self.root)?;
            let dir = self.root.join(format!("pending-{}", candidate.version));
            secure_dir(&dir)?;
            let path = dir.join(name);
            if verify_file(&path, candidate.size, &digest).is_err() {
                let partial = dir.join(format!("{}.partial", uuid::Uuid::new_v4()));
                let result = (|| -> Result<()> {
                    let mut response = get(&format!("{base}{name}"), 1200)?;
                    let mut out = OpenOptions::new()
                        .write(true)
                        .create_new(true)
                        .open(&partial)
                        .map_err(err)?;
                    let mut h = Sha256::new();
                    let mut size = 0;
                    let mut buffer = [0u8; 65536];
                    loop {
                        let n = response.read(&mut buffer).map_err(err)?;
                        if n == 0 {
                            break;
                        }
                        size += n as u64;
                        if size > candidate.size {
                            return Err("下载大小与发行记录不符".into());
                        }
                        h.update(&buffer[..n]);
                        out.write_all(&buffer[..n]).map_err(err)?;
                        self.inner.lock().unwrap().state.percent =
                            Some((size * 100 / candidate.size).min(99));
                    }
                    out.sync_all().map_err(err)?;
                    drop(out);
                    if size != candidate.size || format!("{:x}", h.finalize()) != digest {
                        return Err("下载完整性校验失败".into());
                    }
                    if path.exists() {
                        fs::remove_file(&path).map_err(err)?;
                    }
                    fs::rename(&partial, &path).map_err(err)?;
                    Ok(())
                })();
                let _ = fs::remove_file(&partial);
                result?;
            }
            Ok(Archive {
                path,
                digest,
                size: candidate.size,
            })
        })();
        match result {
            Ok(a) => {
                let mut i = self.inner.lock().unwrap();
                i.state.status = "ready".into();
                i.state.percent = Some(100);
                i.archive = Some(a);
                Ok(serde_json::to_value(&i.state).unwrap())
            }
            Err(e) => Ok(self.fail(e)),
        }
    }
    pub fn reveal_path(&self) -> Option<PathBuf> {
        self.inner
            .lock()
            .unwrap()
            .archive
            .as_ref()
            .and_then(|a| a.path.parent().map(Path::to_owned))
    }
    pub fn installation_failed(&self, message: String) {
        let mut i = self.inner.lock().unwrap();
        i.state.status = if i.archive.is_some() {
            "ready"
        } else {
            "error"
        }
        .into();
        i.state.message = Some(message);
    }
    pub fn prepare_install(&self) -> Result<InstallPlan> {
        let (current, next, archive) = {
            let mut i = self.inner.lock().unwrap();
            if i.state.status != "ready" || !i.state.supported {
                return Err("更新包尚未就绪".into());
            }
            let archive = i.archive.clone().ok_or("更新包尚未就绪")?;
            let next = i.candidate.as_ref().ok_or("未发现新版本")?.version.clone();
            let current = i.state.current_version.clone();
            i.state.status = "installing".into();
            (current, next, archive)
        };
        let result = (|| -> Result<InstallPlan> {
            if version(&next) <= version(&current) {
                return Err("不允许降级或同版本覆盖".into());
            }
            verify_file(&archive.path, archive.size, &archive.digest)?;
            let (target, exe, edition) = installed_target(&current)?;
            if edition != self.edition {
                return Err("安装版型已更改".into());
            }
            let profile =
                fs::canonicalize(self.root.parent().ok_or("用户目录无效")?).map_err(err)?;
            if profile.starts_with(&target) {
                return Err("用户数据位于安装目录内，无法安全更新".into());
            }
            prepare(
                &target,
                &exe,
                &archive.path,
                &next,
                &edition,
                &self.root.join("last-install.txt"),
            )
        })();
        if let Err(ref e) = result {
            self.installation_failed(e.clone());
        }
        result
    }
    pub fn mark_ready(&self) {
        mark_ready();
        let mut i = self.inner.lock().unwrap();
        if !i.ui_ready {
            i.ui_ready = true;
            drop(i);
            let m = self.clone();
            std::thread::spawn(move || m.cleanup_if_due());
        }
    }
}

// Silent, best-effort maintenance; no broad scan of /tmp, Downloads, Applications,
// backend data/backups, or arbitrary directories supplied by the renderer.
fn plain(path: &Path, directory: bool) -> bool {
    let Ok(meta) = fs::symlink_metadata(path) else {
        return false;
    };
    #[cfg(windows)]
    {
        use std::os::windows::fs::MetadataExt;
        // FILE_ATTRIBUTE_REPARSE_POINT includes junctions as well as symlinks.
        if meta.file_attributes() & 0x400 != 0 {
            return false;
        }
    }
    !meta.file_type().is_symlink()
        && if directory {
            meta.is_dir()
        } else {
            meta.is_file()
        }
}
fn aged(path: &Path, now: SystemTime, age: Duration) -> bool {
    fs::symlink_metadata(path)
        .ok()
        .and_then(|m| m.modified().ok())
        .and_then(|t| now.duration_since(t).ok())
        .is_some_and(|d| d >= age)
}
fn uuid_name(s: &str) -> bool {
    uuid::Uuid::parse_str(s).is_ok_and(|id| id.to_string() == s)
}
fn small_text(path: &Path, max: u64) -> Option<String> {
    if !plain(path, false) {
        return None;
    }
    String::from_utf8(bounded(File::open(path).ok()?, max).ok()?).ok()
}
fn clean_cache(root: &Path, current: &str, newest: Option<&str>, now: SystemTime) {
    let Some(current) = version(current) else {
        return;
    };
    if !plain(root, true) {
        return;
    }
    let Ok(entries) = fs::read_dir(root) else {
        return;
    };
    for entry in entries.flatten() {
        let name = entry.file_name();
        let Some(name) = name.to_str() else { continue };
        let path = entry.path();
        if name.strip_prefix("preferences-").is_some_and(uuid_name)
            && plain(&path, false)
            && aged(&path, now, CLEAN_PERIOD)
        {
            let _ = fs::remove_file(path);
            continue;
        }
        let Some(v) = name.strip_prefix("pending-") else {
            continue;
        };
        let Some(number) = version(v) else { continue };
        if !plain(&path, true) {
            continue;
        }
        let obsolete = number <= current || newest.and_then(version).is_some_and(|n| number < n);
        let Ok(files) = fs::read_dir(&path) else {
            continue;
        };
        for file in files.flatten() {
            let fname = file.file_name();
            let Some(fname) = fname.to_str() else {
                continue;
            };
            let f = file.path();
            if !plain(&f, false) || !aged(&f, now, CLEAN_PERIOD) {
                continue;
            }
            let partial = fname.strip_suffix(".partial").is_some_and(uuid_name);
            let archive = obsolete
                && ["full", "lite"]
                    .iter()
                    .any(|edition| asset_name(v, edition).as_deref() == Some(fname));
            if partial || archive {
                let _ = fs::remove_file(f);
            }
        }
        // Non-empty directories, unknown files and non-regular entries survive.
        let _ = fs::remove_dir(path);
    }
}
fn clean_stages(root: &Path, target: &Path, exe: &Path, now: SystemTime) {
    let Some(parent) = target.parent() else {
        return;
    };
    if !plain(root, true) || !plain(parent, true) || !plain(target, true) {
        return;
    }
    let Ok(canonical_root) = root.canonicalize() else {
        return;
    };
    if canonical_root.starts_with(target) {
        return;
    }
    let Ok(entries) = fs::read_dir(parent) else {
        return;
    };
    for entry in entries.flatten() {
        let stage = entry.path();
        if !stage
            .file_name()
            .and_then(|n| n.to_str())
            .is_some_and(|n| n.starts_with(".wepush-update-") && n.len() > 15)
            || !plain(&stage, true)
        {
            continue;
        }
        let Some(text) = small_text(&stage.join("plan.json"), 16 * 1024) else {
            continue;
        };
        let Ok(plan) = serde_json::from_str::<Plan>(&text) else {
            continue;
        };
        if plan.stage != stage
            || plan.target != target
            || plan.exe != exe
            || !plan.staged.starts_with(stage.join("extracted"))
            || !uuid_name(&plan.token)
            || plan.result.file_name().and_then(|x| x.to_str()) != Some("last-install.txt")
            || plan
                .result
                .parent()
                .and_then(|p| p.canonicalize().ok())
                .as_ref()
                != Some(&canonical_root)
            || canonical_root.starts_with(&stage)
        {
            continue;
        }
        let previous = stage.join("previous");
        // If a previous app exists, only a positive, durable helper completion
        // proves it is no longer needed. Missing/late readiness alone cannot
        // resolve an interrupted installation or a timed-out rollback.
        let previous_exists = !matches!(fs::symlink_metadata(&previous), Err(e) if e.kind() == io::ErrorKind::NotFound);
        let receipt = stage.join("completed");
        let completion = small_text(&receipt, 128);
        let ready = stage.join("ready");
        let ready_ok = small_text(&ready, 128).as_deref() == Some(plan.token.as_str());
        let success = completion.as_deref() == Some(format!("success:{}", plan.token).as_str())
            && ready_ok
            && aged(&receipt, now, STAGE_RETENTION);
        let failed = completion.as_deref() == Some(format!("failed:{}", plan.token).as_str())
            && !previous_exists
            && aged(&receipt, now, STAGE_RETENTION);
        // v1.7.0 did not write a completion receipt. Only reclaim a confirmed
        // legacy stage if the old helper already removed its rollback backup.
        let legacy = !previous_exists
            && completion.is_none()
            && ready_ok
            && aged(&ready, now, STAGE_RETENTION);
        if !(success || failed || legacy) {
            continue;
        }
        // Refuse unknown or linked entries; don't delete a directory merely on
        // its prefix. remove_dir_all itself does not follow nested symlinks.
        let Ok(entries) = fs::read_dir(&stage) else {
            continue;
        };
        let mut valid = true;
        let mut payloads = Vec::new();
        for entry in entries {
            let Ok(entry) = entry else {
                valid = false;
                break;
            };
            let p = entry.path();
            let name = entry.file_name();
            match name.to_str() {
                Some("previous" | "extracted" | "failed-new") if plain(&p, true) => {
                    payloads.push((p, true))
                }
                Some("wepush-update-helper" | "wepush-update-helper.exe") if plain(&p, false) => {
                    payloads.push((p, false))
                }
                Some("plan.json" | "ready" | "completed") if plain(&p, false) => {}
                _ => {
                    valid = false;
                    break;
                }
            }
        }
        if !valid {
            continue;
        }
        // Preserve the ownership/proof files until all bulky/locked payloads
        // have been removed. Windows sharing violations are retried next time.
        if payloads.into_iter().any(|(p, dir)| {
            if dir {
                fs::remove_dir_all(p).is_err()
            } else {
                fs::remove_file(p).is_err()
            }
        }) {
            continue;
        }
        for name in ["ready", "completed", "plan.json"] {
            let p = stage.join(name);
            if plain(&p, false) {
                let _ = fs::remove_file(p);
            }
        }
        let _ = fs::remove_dir(&stage);
    }
}

fn marker_path(target: &Path) -> PathBuf {
    if cfg!(target_os = "macos") {
        target.join("Contents/Resources").join(MARKER)
    } else {
        target.join(MARKER)
    }
}
fn validate_identity(target: &Path, v: &str, exe: &Path) -> Result<String> {
    let marker = marker_path(target);
    if !regular_file(&marker) || !regular_file(&target.join(exe)) {
        return Err("安装包身份文件或主程序缺失".into());
    }
    let identity: Value =
        serde_json::from_slice(&bounded(File::open(marker).map_err(err)?, 4096)?).map_err(err)?;
    if identity["product"] != "wepush-next-tauri" || identity["version"] != v {
        return Err("安装包身份或版本不符".into());
    }
    match identity["edition"].as_str() {
        Some("full") => Ok("full".into()),
        Some("lite") => Ok("lite".into()),
        _ => Err("安装包版型无效".into()),
    }
}
fn installed_target(v: &str) -> Result<(PathBuf, PathBuf, String)> {
    let executable = fs::canonicalize(std::env::current_exe().map_err(err)?).map_err(err)?;
    let target = if cfg!(target_os = "macos") {
        executable
            .ancestors()
            .nth(3)
            .ok_or("安装路径无效")?
            .to_owned()
    } else {
        executable.parent().ok_or("安装路径无效")?.to_owned()
    };
    if target.to_string_lossy().contains("/AppTranslocation/")
        || target.to_string_lossy().starts_with("/Volumes/") && cfg!(target_os = "macos")
    {
        return Err("请先将 App 安装到本机可写目录，然后更新".into());
    }
    let name = target
        .file_name()
        .and_then(|n| n.to_str())
        .ok_or("安装文件夹无效")?;
    if cfg!(target_os = "macos") && name != "WePush Next.app"
        || !cfg!(target_os = "macos") && !matches!(name, "WePush Next" | "wepush-next")
    {
        return Err("仅支持独立的 WePush Next 安装目录".into());
    }
    let relative = executable.strip_prefix(&target).map_err(err)?.to_owned();
    let edition = validate_identity(&target, v, &relative)?;
    Ok((target, relative, edition))
}
fn safe_entry(name: &Path) -> Result<PathBuf> {
    let mut path = PathBuf::new();
    for component in name.components() {
        match component {
            Component::Normal(p) => {
                let s = p.to_string_lossy();
                if s.contains(':') || s.contains('\\') || s.contains('\0') {
                    return Err("更新包包含不安全路径".into());
                }
                path.push(p);
            }
            Component::CurDir => {}
            _ => return Err("更新包包含不安全路径".into()),
        }
    }
    if path.as_os_str().is_empty() {
        return Err("更新包包含空路径".into());
    }
    Ok(path)
}
fn unpack(archive: &Path, dest: &Path) -> Result<()> {
    let mut total = 0u64;
    let mut count = 0;
    let mut add = |size: u64| -> Result<()> {
        count += 1;
        total = total.checked_add(size).ok_or("更新包大小溢出")?;
        if count > 100_000 || total > 4 * MAX {
            return Err("解压大小或文件数超出限制".into());
        }
        Ok(())
    };
    if archive.extension().and_then(|e| e.to_str()) == Some("zip") {
        let mut zip = zip::ZipArchive::new(File::open(archive).map_err(err)?).map_err(err)?;
        for i in 0..zip.len() {
            let e = zip.by_index(i).map_err(err)?;
            let relative = safe_entry(e.enclosed_name().as_deref().ok_or("更新包包含不安全路径")?)?;
            let out = dest.join(relative);
            let mode = e.unix_mode().unwrap_or(0o644);
            add(e.size())?;
            if e.is_dir() {
                fs::create_dir_all(&out).map_err(err)?;
                continue;
            }
            if mode & 0o170000 != 0 && mode & 0o170000 != 0o100000 {
                return Err("更新包包含非普通文件".into());
            }
            fs::create_dir_all(out.parent().ok_or("解压路径无效")?).map_err(err)?;
            let mut f = OpenOptions::new()
                .write(true)
                .create_new(true)
                .open(&out)
                .map_err(err)?;
            let size = e.size();
            let copied = io::copy(&mut e.take(size + 1), &mut f).map_err(err)?;
            if copied != size {
                return Err("解压文件大小不符".into());
            }
            #[cfg(unix)]
            {
                use std::os::unix::fs::PermissionsExt;
                fs::set_permissions(&out, fs::Permissions::from_mode(mode & 0o777)).map_err(err)?;
            }
        }
    } else {
        let mut tar = tar::Archive::new(flate2::read::GzDecoder::new(
            File::open(archive).map_err(err)?,
        ));
        for e in tar.entries().map_err(err)? {
            let e = e.map_err(err)?;
            let relative = safe_entry(&e.path().map_err(err)?)?;
            let kind = e.header().entry_type();
            let size = e.size();
            add(size)?;
            let out = dest.join(relative);
            if kind.is_dir() {
                fs::create_dir_all(&out).map_err(err)?;
                continue;
            }
            if !kind.is_file() {
                return Err("更新包包含非普通文件".into());
            }
            let mode = e.header().mode().map_err(err)?;
            fs::create_dir_all(out.parent().ok_or("解压路径无效")?).map_err(err)?;
            let mut f = OpenOptions::new()
                .write(true)
                .create_new(true)
                .open(&out)
                .map_err(err)?;
            if io::copy(&mut e.take(size + 1), &mut f).map_err(err)? != size {
                return Err("解压文件大小不符".into());
            }
            #[cfg(unix)]
            {
                use std::os::unix::fs::PermissionsExt;
                fs::set_permissions(&out, fs::Permissions::from_mode(mode & 0o777)).map_err(err)?;
            }
        }
    }
    Ok(())
}
fn only_dir(path: &Path) -> Result<PathBuf> {
    let items: Vec<_> = fs::read_dir(path)
        .map_err(err)?
        .collect::<std::result::Result<_, _>>()
        .map_err(err)?;
    if items.len() != 1 || !items[0].file_type().map_err(err)?.is_dir() {
        return Err("更新包必须仅包含一个应用目录".into());
    }
    Ok(items[0].path())
}
#[derive(Serialize, Deserialize)]
struct Plan {
    target: PathBuf,
    exe: PathBuf,
    staged: PathBuf,
    stage: PathBuf,
    result: PathBuf,
    parent: u32,
    token: String,
}
pub struct InstallPlan {
    plan: Plan,
    helper: PathBuf,
    plan_path: PathBuf,
}
impl InstallPlan {
    pub fn launch(&self) -> Result<()> {
        Command::new(&self.helper)
            .arg("--wepush-update-helper")
            .arg(&self.plan_path)
            .stdin(Stdio::null())
            .stdout(Stdio::null())
            .stderr(Stdio::null())
            .spawn()
            .map_err(err)?;
        Ok(())
    }
    pub fn cancel(&self) {
        let _ = fs::remove_dir_all(&self.plan.stage);
    }
}
fn prepare(
    target: &Path,
    exe: &Path,
    archive: &Path,
    next: &str,
    edition: &str,
    result: &Path,
) -> Result<InstallPlan> {
    let parent = target.parent().ok_or("安装路径无效")?;
    let dir = tempfile::Builder::new()
        .prefix(".wepush-update-")
        .tempdir_in(parent)
        .map_err(|_| "安装目录不可写，请手动下载安装新版".to_owned())?;
    let stage = dir.path().to_owned();
    let extracted = stage.join("extracted");
    fs::create_dir(&extracted).map_err(err)?;
    unpack(archive, &extracted)?;
    let mut staged = only_dir(&extracted)?;
    if staged
        .file_name()
        .and_then(|s| s.to_str())
        .is_some_and(|s| s.starts_with("wepush-next-desktop-tauri-"))
    {
        staged = only_dir(&staged)?;
    }
    if staged.file_name() != target.file_name() {
        return Err("更新包应用目录不匹配".into());
    }
    if validate_identity(&staged, next, exe)? != edition {
        return Err("更新包版型不匹配".into());
    }
    // The native executable is copied from the current app, not from an untrusted script.
    // On macOS validate the staged bundle's existing signature; do not remove quarantine or re-sign it.
    #[cfg(target_os = "macos")]
    {
        let check = Command::new("/usr/bin/codesign")
            .args(["--verify", "--deep", "--strict"])
            .arg(&staged)
            .output()
            .map_err(err)?;
        if !check.status.success() {
            return Err("新版 App 的系统签名完整性校验失败".into());
        }
    }
    let helper = stage.join(if cfg!(windows) {
        "wepush-update-helper.exe"
    } else {
        "wepush-update-helper"
    });
    fs::copy(target.join(exe), &helper).map_err(err)?;
    let plan = Plan {
        target: target.to_owned(),
        exe: exe.to_owned(),
        staged,
        stage: stage.clone(),
        result: result.to_owned(),
        parent: std::process::id(),
        token: uuid::Uuid::new_v4().to_string(),
    };
    let plan_path = stage.join("plan.json");
    fs::write(&plan_path, serde_json::to_vec(&plan).map_err(err)?).map_err(err)?;
    // Stage is intentionally retained until the independent helper completes.
    let _ = dir.keep();
    Ok(InstallPlan {
        plan,
        helper,
        plan_path,
    })
}
fn alive(pid: u32) -> bool {
    #[cfg(unix)]
    {
        Command::new("/bin/kill")
            .args(["-0", &pid.to_string()])
            .stdout(Stdio::null())
            .stderr(Stdio::null())
            .status()
            .is_ok_and(|s| s.success())
    }
    #[cfg(windows)]
    {
        let filter = format!("PID eq {pid}");
        Command::new("tasklist.exe")
            .args(["/FI", &filter, "/FO", "CSV", "/NH"])
            .output()
            .is_ok_and(|o| String::from_utf8_lossy(&o.stdout).contains(&format!("\",\"{pid}\",")))
    }
}
fn launch_app(
    target: &Path,
    exe: &Path,
    ready: Option<(&Path, &str)>,
) -> io::Result<std::process::Child> {
    // Use LaunchServices for macOS, preserving the system’s normal security
    // policy and first-launch UI. Never run a staged app directly to bypass it.
    #[cfg(target_os = "macos")]
    let mut command = {
        let _ = exe;
        let mut c = Command::new("/usr/bin/open");
        c.args(["-n", "-W", "-a"]).arg(target);
        c
    };
    #[cfg(not(target_os = "macos"))]
    let mut command = Command::new(target.join(exe));
    if let Some((path, token)) = ready {
        #[cfg(target_os = "macos")]
        command.arg("--args");
        command.arg("--wepush-update-ready").arg(path).arg(token);
    }
    command
        .current_dir(target)
        .stdin(Stdio::null())
        .stdout(Stdio::null())
        .stderr(Stdio::null())
        .spawn()
}
fn report(plan: &Plan, text: &str) {
    let _ = fs::write(&plan.result, text);
}
fn rollback(plan: &Plan, backup: &Path) -> Result<()> {
    let failed = plan.stage.join("failed-new");
    if plan.target.exists() {
        fs::rename(&plan.target, &failed).map_err(err)?;
    }
    fs::rename(backup, &plan.target).map_err(err)?;
    Ok(())
}
fn perform_install(plan: &Plan) -> Result<()> {
    let wait = Instant::now();
    while alive(plan.parent) {
        if wait.elapsed() > Duration::from_secs(45) {
            return Err("原客户端尚未退出，未替换任何文件".into());
        }
        std::thread::sleep(Duration::from_millis(200))
    }
    let backup = plan.stage.join("previous");
    let ready = plan.stage.join("ready");
    fs::rename(&plan.target, &backup).map_err(err)?;
    if let Err(e) = fs::rename(&plan.staged, &plan.target) {
        fs::rename(&backup, &plan.target).map_err(|restore| {
            format!(
                "替换失败且恢复失败：{restore}；旧版备份保留在 {}",
                backup.display()
            )
        })?;
        let _ = launch_app(&plan.target, &plan.exe, None);
        return Err(format!("替换失败，已恢复旧版：{e}"));
    }
    match launch_app(&plan.target, &plan.exe, Some((&ready, &plan.token))) {
        Ok(mut child) => {
            let start = Instant::now();
            loop {
                if fs::read_to_string(&ready).ok().as_deref() == Some(plan.token.as_str()) {
                    report(plan, "更新安装成功，新版客户端已启动。");
                    let _ = fs::remove_dir_all(&backup);
                    // The helper writes its completion receipt before exiting.
                    // Periodic maintenance can retry locked files without losing
                    // ownership/readiness evidence (especially on Windows).
                    return Ok(());
                }
                if child.try_wait().map_err(err)?.is_some() {
                    rollback(plan, &backup)?;
                    let _ = launch_app(&plan.target, &plan.exe, None);
                    return Err("新版启动失败，已恢复旧版".into());
                }
                if start.elapsed() > Duration::from_secs(90) {
                    // Do not forcibly terminate a running app or backend. Preserve rollback data.
                    return Err(format!(
                        "新版未确认就绪；仍在运行，旧版备份保留在 {}",
                        backup.display()
                    ));
                }
                std::thread::sleep(Duration::from_millis(250));
            }
        }
        Err(e) => {
            rollback(plan, &backup)?;
            let _ = launch_app(&plan.target, &plan.exe, None);
            Err(format!("新版无法启动，已恢复旧版：{e}"))
        }
    }
}
/// Called before constructing Tauri/WebView. Only a locally generated plan in the
/// install filesystem is accepted; this mode does not consume untrusted release metadata.
pub fn run_helper_if_requested() -> bool {
    let args: Vec<_> = std::env::args_os().collect();
    if args.get(1).and_then(|x| x.to_str()) != Some("--wepush-update-helper") {
        return false;
    }
    let result = (|| -> Result<()> {
        let path = PathBuf::from(args.get(2).ok_or("缺少更新计划")?);
        let plan: Plan =
            serde_json::from_slice(&bounded(File::open(&path).map_err(err)?, 16 * 1024)?)
                .map_err(err)?;
        let stage = fs::canonicalize(&plan.stage).map_err(err)?;
        let helper = fs::canonicalize(std::env::current_exe().map_err(err)?).map_err(err)?;
        if stage != plan.stage
            || path != stage.join("plan.json")
            || helper.parent() != Some(stage.as_path())
            || !stage
                .file_name()
                .and_then(|p| p.to_str())
                .is_some_and(|s| s.starts_with(".wepush-update-"))
            || plan.target.parent() != stage.parent()
            || !plan.staged.starts_with(stage.join("extracted"))
            || safe_entry(&plan.exe)? != plan.exe
            || uuid::Uuid::parse_str(&plan.token).is_err()
        {
            return Err("更新计划路径无效".into());
        }
        let r = perform_install(&plan);
        if let Err(ref e) = r {
            report(&plan, e);
        }
        // Last write by the helper: bound outcome to this exact plan. Failure
        // never authorizes deleting a still-present previous application.
        let completion = format!(
            "{}:{}",
            if r.is_ok() { "success" } else { "failed" },
            plan.token
        );
        if let Ok(mut file) = OpenOptions::new()
            .create_new(true)
            .write(true)
            .open(stage.join("completed"))
        {
            let _ = file.write_all(completion.as_bytes());
            let _ = file.sync_all();
        }
        r
    })();
    if let Err(e) = result {
        eprintln!("WePush updater: {e}");
    }
    true
}
/// Call only after the real front-end has initialized. Readiness never triggers
/// an installation; it confirms a replacement that the user already requested.
pub fn mark_ready() {
    let args: Vec<_> = std::env::args_os().collect();
    let Some(index) = args.iter().position(|arg| arg == "--wepush-update-ready") else {
        return;
    };
    let (Some(path), Some(token)) = (args.get(index + 1), args.get(index + 2)) else {
        return;
    };
    let path = PathBuf::from(path);
    let Some(token) = token.to_str() else { return };
    let Some(stage) = path.parent() else { return };
    if path.file_name().and_then(|s| s.to_str()) != Some("ready")
        || !stage
            .file_name()
            .and_then(|s| s.to_str())
            .is_some_and(|n| n.starts_with(".wepush-update-"))
        || uuid::Uuid::parse_str(token).is_err()
    {
        return;
    }
    let Ok(data) = fs::read(stage.join("plan.json")) else {
        return;
    };
    let Ok(plan) = serde_json::from_slice::<Plan>(&data) else {
        return;
    };
    if plan.token != token
        || plan.stage != stage
        || std::env::current_exe()
            .ok()
            .and_then(|p| fs::canonicalize(p).ok())
            .as_ref()
            != Some(&plan.target.join(&plan.exe))
    {
        return;
    }
    if let Ok(mut file) = OpenOptions::new().create_new(true).write(true).open(path) {
        let _ = file.write_all(token.as_bytes());
        let _ = file.sync_all();
    }
}
#[cfg(test)]
mod tests {
    use super::*;
    use ed25519_dalek::{Signer, SigningKey};
    #[test]
    fn cleanup_only_reclaims_known_stale_cache_files() {
        let tmp = tempfile::tempdir().unwrap();
        let root = tmp.path().join("updates-tauri");
        fs::create_dir(&root).unwrap();
        let archive = |v: &str| {
            let dir = root.join(format!("pending-{v}"));
            fs::create_dir_all(&dir).unwrap();
            let path = dir.join(asset_name(v, "full").unwrap());
            fs::write(&path, b"archive").unwrap();
            path
        };
        let installed = archive("1.7.0");
        let superseded = archive("1.7.1");
        let future = archive("1.7.2");
        let partial = future
            .parent()
            .unwrap()
            .join(format!("{}.partial", uuid::Uuid::new_v4()));
        let prefs = root.join(format!("preferences-{}", uuid::Uuid::new_v4()));
        let unknown = installed.parent().unwrap().join("user-file.txt");
        let actual_prefs = root.join("preferences.json");
        let result = root.join("last-install.txt");
        let database = tmp.path().join("wepush-next.db");
        for path in [
            &partial,
            &prefs,
            &unknown,
            &actual_prefs,
            &result,
            &database,
        ] {
            fs::write(path, b"keep or clean according to ownership").unwrap();
        }
        clean_cache(&root, "1.7.0", Some("1.7.2"), SystemTime::now());
        for path in [&installed, &superseded, &future, &partial, &prefs] {
            assert!(path.exists());
        }
        let then = SystemTime::now() + CLEAN_PERIOD + Duration::from_secs(60);
        clean_cache(&root, "1.7.0", Some("1.7.2"), then);
        for path in [&installed, &superseded, &partial, &prefs] {
            assert!(!path.exists());
        }
        for path in [&future, &unknown, &actual_prefs, &result, &database] {
            assert!(path.exists());
        }
        assert!(!superseded.parent().unwrap().exists());
        clean_cache(&root, "1.7.0", Some("1.7.2"), then);
        assert!(future.exists());
    }
    #[test]
    fn cleanup_only_removes_proven_completed_stages() {
        let tmp = tempfile::tempdir().unwrap();
        let parent = tmp.path().canonicalize().unwrap();
        let root = parent.join("updates-tauri");
        let target = parent.join("WePush Next.app");
        let exe = Path::new("wepush-next-tauri");
        fs::create_dir(&root).unwrap();
        fs::create_dir(&target).unwrap();
        fs::write(target.join(exe), b"current").unwrap();
        let make =
            |name: &str, previous: bool, ready: bool, receipt: Option<&str>, foreign: bool| {
                let stage = parent.join(format!(".wepush-update-{name}"));
                fs::create_dir(&stage).unwrap();
                let plan = Plan {
                    target: if foreign {
                        parent.join("another.app")
                    } else {
                        target.clone()
                    },
                    exe: exe.to_owned(),
                    staged: stage.join("extracted/WePush Next.app"),
                    stage: stage.clone(),
                    result: root.join("last-install.txt"),
                    parent: 0,
                    token: uuid::Uuid::new_v4().to_string(),
                };
                fs::write(stage.join("plan.json"), serde_json::to_vec(&plan).unwrap()).unwrap();
                fs::write(stage.join("wepush-update-helper"), b"helper").unwrap();
                if previous {
                    fs::create_dir(stage.join("previous")).unwrap();
                    fs::write(stage.join("previous/old-app"), b"recovery").unwrap();
                }
                if ready {
                    fs::write(stage.join("ready"), &plan.token).unwrap();
                }
                if let Some(receipt) = receipt {
                    fs::write(stage.join("completed"), format!("{receipt}:{}", plan.token))
                        .unwrap();
                }
                stage
            };
        let confirmed = make("confirmed", true, true, Some("success"), false);
        let restored = make("restored", false, false, Some("failed"), false);
        let legacy = make("legacy", false, true, None, false);
        let legacy_backup = make("legacy-backup", true, true, None, false);
        let unknown = make("unknown", true, false, None, false);
        let failure = make("failure", true, false, Some("failed"), false);
        let no_ready = make("no-ready", true, false, Some("success"), false);
        let foreign = make("foreign", true, true, Some("success"), true);
        let user = make("user", false, true, Some("success"), false);
        fs::write(user.join("keep-me"), b"unrecognized user file").unwrap();
        let unowned = parent.join(".wepush-update-unowned");
        fs::create_dir(&unowned).unwrap();
        let wrong_token = make("wrong-token", false, true, Some("success"), false);
        fs::write(wrong_token.join("ready"), "not the token").unwrap();
        clean_stages(&root, &target, exe, SystemTime::now());
        assert!(confirmed.exists() && restored.exists() && legacy.exists());
        let then = SystemTime::now() + STAGE_RETENTION + Duration::from_secs(60);
        clean_stages(&root, &target, exe, then);
        assert!(!confirmed.exists() && !restored.exists() && !legacy.exists());
        for path in [
            legacy_backup,
            unknown,
            failure,
            no_ready,
            foreign,
            user,
            unowned,
            wrong_token,
        ] {
            assert!(path.exists(), "must preserve {}", path.display());
        }
        assert_eq!(fs::read(target.join(exe)).unwrap(), b"current");
    }
    #[cfg(unix)]
    #[test]
    fn cleanup_refuses_linked_cache_and_stage_directories() {
        use std::os::unix::fs::symlink;
        let tmp = tempfile::tempdir().unwrap();
        let root = tmp.path().join("updates-tauri");
        let outside = tmp.path().join("outside");
        fs::create_dir(&root).unwrap();
        fs::create_dir(&outside).unwrap();
        let file = outside.join(asset_name("1.7.0", "full").unwrap());
        fs::write(&file, b"unrelated").unwrap();
        symlink(&outside, root.join("pending-1.7.0")).unwrap();
        let partial = root.join("pending-1.7.1");
        fs::create_dir(&partial).unwrap();
        let link = partial.join(format!("{}.partial", uuid::Uuid::new_v4()));
        symlink(&file, &link).unwrap();
        let target = tmp.path().join("WePush Next.app");
        fs::create_dir(&target).unwrap();
        let stage = tmp.path().join(".wepush-update-link");
        symlink(&outside, &stage).unwrap();
        let then = SystemTime::now() + STAGE_RETENTION + Duration::from_secs(60);
        clean_cache(&root, "1.7.1", None, then);
        clean_stages(&root, &target, Path::new("app"), then);
        assert_eq!(fs::read(&file).unwrap(), b"unrelated");
        assert!(fs::symlink_metadata(&link)
            .unwrap()
            .file_type()
            .is_symlink());
        assert!(fs::symlink_metadata(&stage)
            .unwrap()
            .file_type()
            .is_symlink());
    }
    #[test]
    fn preferences_enable_updates_for_new_profiles_and_keep_saved_opt_outs() {
        let tmp = tempfile::tempdir().unwrap();
        let path = tmp.path().join("preferences.json");
        let (prefs, configured) = Preferences::load(&path);
        assert!(!configured);
        assert_eq!(
            prefs,
            Preferences {
                auto_check: true,
                auto_download: true
            }
        );
        for (data, expected) in [
            (
                r#"{"autoCheck":false,"autoDownload":false}"#,
                Preferences::disabled(),
            ),
            (r#"{"autoCheck":false}"#, Preferences::disabled()),
            (
                r#"{"autoCheck":true,"autoDownload":false}"#,
                Preferences {
                    auto_check: true,
                    auto_download: false,
                },
            ),
            (
                r#"{"autoDownload":false}"#,
                Preferences {
                    auto_check: true,
                    auto_download: false,
                },
            ),
            (r#"{"autoCheck":true}"#, Preferences::default()),
            ("invalid", Preferences::disabled()),
        ] {
            fs::write(&path, data).unwrap();
            let (loaded, configured) = Preferences::load(&path);
            assert!(configured);
            assert_eq!(loaded, expected);
        }
    }
    #[test]
    fn cleanup_scheduler_waits_for_renderer_and_idle_updater() {
        let tmp = tempfile::tempdir().unwrap();
        let root = tmp.path().join("updates-tauri");
        fs::create_dir_all(&root).unwrap();
        fs::write(
            root.join("preferences.json"),
            br#"{"autoCheck":false,"autoDownload":false}"#,
        )
        .unwrap();
        let m = UpdateManager::new(tmp.path().to_owned(), "1.7.0".into());
        m.cleanup_if_due();
        assert!(m.inner.lock().unwrap().last_cleanup.is_none());
        {
            let mut i = m.inner.lock().unwrap();
            i.ui_ready = true;
            i.state.status = "installing".into();
            assert!(!i.state.preferences.auto_check);
        }
        m.cleanup_if_due();
        assert!(m.inner.lock().unwrap().last_cleanup.is_none());
        m.inner.lock().unwrap().state.status = "idle".into();
        m.cleanup_if_due();
        let first = m.inner.lock().unwrap().last_cleanup.unwrap();
        m.cleanup_if_due();
        assert_eq!(m.inner.lock().unwrap().last_cleanup.unwrap(), first);
    }
    #[test]
    fn signed_manifest_rejects_tampering() {
        let key = SigningKey::from_bytes(&[7; 32]);
        let sums =
            b"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa  sample.zip\n";
        let tag = "next-v1.7.1";
        let m = Metadata {
            format: "wepush-next-release-v1".into(),
            repository: "rememberber/WePush".into(),
            tag: tag.into(),
            commit: "a".repeat(40),
            key_id: "wepush-next-official-2026".into(),
            checksum_sha256: hash(sums),
        };
        let mut bytes = serde_json::to_vec(&m).unwrap();
        bytes.push(b'\n');
        let mut input = DOMAIN.to_vec();
        input.extend(&bytes);
        let sig = key.sign(&input).to_bytes();
        assert!(verify_metadata(&bytes, &sig, sums, tag, &key.verifying_key()).is_ok());
        assert!(verify_metadata(&bytes, &sig, b"modified", tag, &key.verifying_key()).is_err());
        assert!(verify_metadata(&bytes, &sig, sums, "next-v1.7.2", &key.verifying_key()).is_err());
        assert!(verify_metadata(&bytes, &sig, sums, tag, &pinned_key().unwrap()).is_err());
    }
    #[test]
    fn archive_only_selects_tauri() {
        let v = "1.7.1";
        let name = asset_name(v, "full").unwrap();
        let r = json!([{"tag_name":"next-v1.7.1","draft":false,"prerelease":false,"assets":[{"name":"wepush-next-desktop-1.7.1-macos-arm64.zip","size":100},{"name":"SHA256SUMS"},{"name":"release-metadata.json"},{"name":"release-metadata.json.sig"}]}]);
        assert!(select(&r, "full").unwrap().unwrap().file.is_none());
        let mut r = r;
        r[0]["assets"][0]["name"] = json!(name);
        assert!(select(&r, "full").unwrap().unwrap().file.is_some());
        assert!(select(&r, "lite").unwrap().unwrap().file.is_none());
        r[0]["assets"][0]["name"] = json!(asset_name(v, "lite").unwrap());
        assert!(select(&r, "lite").unwrap().unwrap().file.is_some());
    }
    #[test]
    fn rejects_traversal() {
        assert!(safe_entry(Path::new("../outside")).is_err());
        assert!(safe_entry(Path::new("/root")).is_err());
        assert!(safe_entry(Path::new("safe/inside")).is_ok());
    }
    #[test]
    fn package_identity_and_checksum_are_exact() {
        let root = tempfile::tempdir().unwrap();
        let target = root.path().join("WePush Next.app");
        let exe = if cfg!(target_os = "macos") {
            PathBuf::from("Contents/MacOS/wepush-next-tauri")
        } else {
            PathBuf::from("wepush-next-tauri")
        };
        fs::create_dir_all(target.join(&exe).parent().unwrap()).unwrap();
        fs::write(target.join(&exe), b"synthetic executable").unwrap();
        let marker = marker_path(&target);
        fs::create_dir_all(marker.parent().unwrap()).unwrap();
        fs::write(
            &marker,
            br#"{"product":"wepush-next-tauri","version":"1.7.1","edition":"lite"}"#,
        )
        .unwrap();
        assert_eq!(validate_identity(&target, "1.7.1", &exe).unwrap(), "lite");
        assert!(validate_identity(&target, "1.7.2", &exe).is_err());
        fs::write(
            &marker,
            br#"{"product":"wepush-next-desktop","version":"1.7.1","edition":"lite"}"#,
        )
        .unwrap();
        assert!(validate_identity(&target, "1.7.1", &exe).is_err());
        let line = format!("{}  file.zip\n", "a".repeat(64));
        assert_eq!(
            checksum(line.as_bytes(), "file.zip").unwrap(),
            "a".repeat(64)
        );
        assert!(checksum(format!("{line}{line}").as_bytes(), "file.zip").is_err());
    }
    // Run after BOTH actual native archives are built; exercise the exact
    // production extraction, edition and macOS signature checks without launching
    // or replacing any installed application.
    #[test]
    #[ignore = "requires local Full and Lite packaged archives"]
    fn packaged_archives_prepare_update() {
        let root = tempfile::tempdir().unwrap();
        let release = Path::new(env!("CARGO_MANIFEST_DIR"))
            .parent()
            .unwrap()
            .join("release");
        let version = env!("CARGO_PKG_VERSION");
        let target = root.path().join(if cfg!(target_os = "macos") {
            "WePush Next.app"
        } else {
            "WePush Next"
        });
        let exe = PathBuf::from(if cfg!(target_os = "macos") {
            "Contents/MacOS/wepush-next-tauri"
        } else if cfg!(windows) {
            "wepush-next-tauri.exe"
        } else {
            "wepush-next-tauri"
        });
        fs::create_dir_all(target.join(&exe).parent().unwrap()).unwrap();
        fs::write(
            target.join(&exe),
            b"isolated previous application placeholder",
        )
        .unwrap();
        for edition in ["full", "lite"] {
            let archive = release.join(asset_name(version, edition).unwrap());
            let plan = prepare(
                &target,
                &exe,
                &archive,
                version,
                edition,
                &root.path().join("result"),
            )
            .expect("actual package must be accepted by update preparation");
            assert_eq!(
                validate_identity(&plan.plan.staged, version, &exe).unwrap(),
                edition
            );
            plan.cancel();
            assert_eq!(
                fs::read(target.join(&exe)).unwrap(),
                b"isolated previous application placeholder"
            );
        }
    }
    #[test]
    fn rollback_restores_previous() {
        let root = tempfile::tempdir().unwrap();
        let stage = root.path().join("stage");
        let target = root.path().join("app");
        let backup = stage.join("previous");
        fs::create_dir_all(&backup).unwrap();
        fs::create_dir_all(&target).unwrap();
        fs::write(backup.join("version"), "old").unwrap();
        fs::write(target.join("version"), "new").unwrap();
        let p = Plan {
            target: target.clone(),
            exe: "app".into(),
            staged: stage.join("new"),
            stage: stage.clone(),
            result: root.path().join("result"),
            parent: 0,
            token: String::new(),
        };
        rollback(&p, &backup).unwrap();
        assert_eq!(fs::read_to_string(target.join("version")).unwrap(), "old");
        assert_eq!(
            fs::read_to_string(stage.join("failed-new/version")).unwrap(),
            "new"
        );
    }
}
