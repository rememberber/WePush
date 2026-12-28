// Native commands are an allowlist, not a general filesystem or process bridge.
use serde_json::{json, Value};
use std::{
    fs,
    io::Read,
    path::{Path, PathBuf},
    process::{Command, Stdio},
    sync::Mutex,
    thread,
    time::{Duration, Instant},
};
use tauri::AppHandle;
use tauri_plugin_autostart::ManagerExt as AutostartExt;
use tauri_plugin_dialog::{DialogExt, MessageDialogButtons, MessageDialogKind};
use tauri_plugin_opener::OpenerExt;

const KEYRING_SERVICE: &str = "com.fangxuele.wepush.next.tauri";
const KEYRING_ACCOUNT: &str = "api-token";
const MAX_OUTPUT: u64 = 1024 * 1024;
static NATIVE_OPERATION: Mutex<()> = Mutex::new(());

fn result(ok: bool, message: impl Into<String>, output: impl Into<String>) -> Value {
    json!({"ok": ok, "message": message.into(), "output": output.into()})
}
fn fail(message: impl Into<String>) -> Value {
    result(false, message, "")
}
fn string_arg<'a>(args: &'a Value, name: &str) -> Result<&'a str, String> {
    args.get(name)
        .and_then(Value::as_str)
        .ok_or_else(|| format!("无效参数：{name}"))
}

pub fn choose_directory(app: &AppHandle, title: &str) -> Result<Option<PathBuf>, String> {
    app.dialog()
        .file()
        .set_title(title)
        .blocking_pick_folder()
        .map(|p| p.into_path().map_err(|_| "仅支持本机目录".to_owned()))
        .transpose()
}

pub fn confirm(app: &AppHandle, title: &str, detail: &str) -> bool {
    app.dialog()
        .message(detail)
        .title(title)
        .kind(MessageDialogKind::Warning)
        .buttons(MessageDialogButtons::OkCancelCustom(
            "继续".into(),
            "取消".into(),
        ))
        .blocking_show()
}

/// Only callers in Rust may supply the fixed app-owned directory.
pub fn open_directory(app: &AppHandle, path: &Path) -> Result<(), String> {
    if !path.is_absolute() || !path.is_dir() {
        return Err("本机目录不存在".into());
    }
    app.opener()
        .open_path(path.to_str().ok_or("无效本机目录")?, None::<&str>)
        .map_err(|e| format!("无法打开系统文件管理器：{e}"))
}

pub fn set_launch_at_login(app: &AppHandle, enabled: bool) -> Result<(), String> {
    if cfg!(debug_assertions) {
        return Err("开发模式不写入系统登录启动项".into());
    }
    let manager = app.autolaunch();
    if enabled {
        manager.enable()
    } else {
        manager.disable()
    }
    .map_err(|_| "无法修改系统登录启动项".to_owned())?;
    if manager
        .is_enabled()
        .map_err(|_| "无法检查系统登录启动项".to_owned())?
        != enabled
    {
        return Err("系统未接受登录启动设置".into());
    }
    Ok(())
}

fn secure_entry(app: &AppHandle) -> Result<keyring::Entry, String> {
    use sha2::{Digest, Sha256};
    let profile = crate::profile_directory(app)?;
    let digest = hex::encode(Sha256::digest(profile.to_string_lossy().as_bytes()));
    keyring::Entry::new(KEYRING_SERVICE, &format!("{KEYRING_ACCOUNT}-{digest}"))
        .map_err(|_| "系统安全存储不可用；不会保存明文 Token".into())
}
fn token_marker(app: &AppHandle) -> Result<PathBuf, String> {
    Ok(crate::profile_directory(app)?.join("token-in-keyring"))
}
pub(crate) fn token_load(app: &AppHandle) -> Result<Value, String> {
    // Fresh profiles don't touch Keychain/Secret Service. Never decrypt or import
    // Electron's api-token.enc. Users explicitly re-enter their token on migration.
    if !token_marker(app)?.is_file() {
        return Ok(json!(""));
    }
    match secure_entry(app)?.get_password() {
        Ok(password) => Ok(json!(password)),
        Err(keyring::Error::NoEntry) => Ok(json!("")),
        Err(_) => Err("无法读取系统安全存储；请解锁后重试".into()),
    }
}
pub(crate) fn token_save(app: &AppHandle, token: &str) -> Result<Value, String> {
    let token = token.trim();
    if token.is_empty() {
        return token_clear(app);
    }
    if token.len() > 8192 || token.chars().any(char::is_control) {
        return Err("无效的 API Token".into());
    }
    let marker = token_marker(app)?;
    persist_token(&marker, &secure_entry(app)?, token)?;
    Ok(Value::Null)
}
pub(crate) fn persist_token(
    marker: &Path,
    entry: &keyring::Entry,
    token: &str,
) -> Result<(), String> {
    let parent = marker.parent().ok_or("无法定位桌面配置目录")?;
    fs::create_dir_all(parent).map_err(|_| "无法创建桌面配置目录")?;
    // Prepare only the non-secret marker before updating the vault. A marker
    // failure must never erase a previously valid credential.
    let created = match fs::symlink_metadata(marker) {
        Ok(metadata) if metadata.is_file() => false,
        Ok(_) => return Err("凭证标记不是普通文件".into()),
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => {
            use std::io::Write;
            let mut options = fs::OpenOptions::new();
            options.write(true).create_new(true);
            #[cfg(unix)]
            {
                use std::os::unix::fs::OpenOptionsExt;
                options.mode(0o600);
            }
            let mut file = options.open(marker).map_err(|_| "无法创建凭证位置标记")?;
            if file.write_all(b"stored in OS credential vault\n").is_err() {
                let _ = fs::remove_file(marker);
                return Err("无法保存凭证位置标记".into());
            }
            true
        }
        Err(_) => return Err("无法检查凭证位置标记".into()),
    };
    if entry.set_password(token).is_err() {
        if created {
            let _ = fs::remove_file(marker);
        }
        return Err("系统安全存储不可用；为避免明文落盘，拒绝保存 API Token".into());
    }
    Ok(())
}

pub(crate) fn token_clear(app: &AppHandle) -> Result<Value, String> {
    let marker = token_marker(app)?;
    if marker.is_file() {
        match secure_entry(app)?.delete_credential() {
            Ok(()) | Err(keyring::Error::NoEntry) => {}
            Err(_) => return Err("无法清除系统安全存储中的 Token；请解锁后重试".into()),
        }
        match fs::remove_file(marker) {
            Ok(()) => {}
            Err(e) if e.kind() == std::io::ErrorKind::NotFound => {}
            Err(_) => return Err("无法清除凭证位置标记".into()),
        }
    }
    Ok(Value::Null)
}

fn valid_plugin_name(name: &str) -> bool {
    name.len() > 4
        && name.len() <= 255
        && name.ends_with(".zip")
        && !name.starts_with(['.', '-'])
        && name
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b"._-".contains(&b))
}
fn staged_name(output: &str) -> Option<&str> {
    output.split(['\r', '\n']).rev().find_map(|line| {
        let name = line.trim().strip_prefix("Verified signature and staged ")?;
        valid_plugin_name(name).then_some(name)
    })
}

fn read_bounded(file: fs::File) -> Result<String, String> {
    let mut bytes = Vec::new();
    file.take(MAX_OUTPUT + 1)
        .read_to_end(&mut bytes)
        .map_err(|_| "无法读取本机工具输出")?;
    if bytes.len() as u64 > MAX_OUTPUT {
        return Err("本机工具输出超过限制".into());
    }
    Ok(String::from_utf8_lossy(&bytes).trim().to_owned())
}

/// Redirect output into private temporary files to avoid pipe deadlocks and bound
/// both execution time and retained output. Only fixed commands reach this helper.
fn run(command: &mut Command, timeout: Duration) -> Result<(bool, String, String), String> {
    use std::io::{Seek, SeekFrom};
    let mut stdout = tempfile::tempfile().map_err(|_| "无法创建工具输出")?;
    let mut stderr = tempfile::tempfile().map_err(|_| "无法创建工具输出")?;
    command
        .stdin(Stdio::null())
        .stdout(Stdio::from(
            stdout.try_clone().map_err(|_| "无法读取工具输出")?,
        ))
        .stderr(Stdio::from(
            stderr.try_clone().map_err(|_| "无法读取工具输出")?,
        ));
    let mut child = command
        .spawn()
        .map_err(|e| format!("无法启动本机工具：{e}"))?;
    let start = Instant::now();
    let status = loop {
        if let Some(status) = child.try_wait().map_err(|_| "无法检查本机工具运行状态")?
        {
            break status;
        }
        if start.elapsed() >= timeout
            || stdout.metadata().map(|m| m.len()).unwrap_or(MAX_OUTPUT + 1) > MAX_OUTPUT
            || stderr.metadata().map(|m| m.len()).unwrap_or(MAX_OUTPUT + 1) > MAX_OUTPUT
        {
            let _ = child.kill();
            let _ = child.wait();
            return Err("本机工具执行超时或输出超限；请检查工具状态，勿盲目重试".into());
        }
        thread::sleep(Duration::from_millis(50));
    };
    stdout
        .seek(SeekFrom::Start(0))
        .map_err(|_| "无法读取工具输出")?;
    stderr
        .seek(SeekFrom::Start(0))
        .map_err(|_| "无法读取工具输出")?;
    Ok((
        status.success(),
        read_bounded(stdout)?,
        read_bounded(stderr)?,
    ))
}

#[cfg(target_os = "macos")]
fn shell_quote(value: &str) -> String {
    format!("'{}'", value.replace('\'', "'\\''"))
}
#[cfg(target_os = "windows")]
fn ps_quote(value: &str) -> String {
    format!("'{}'", value.replace('\'', "''"))
}
#[cfg(target_os = "windows")]
fn windows_system(relative: &str) -> PathBuf {
    PathBuf::from(std::env::var_os("SystemRoot").unwrap_or_else(|| "C:\\Windows".into()))
        .join("System32")
        .join(relative)
}

fn installed_release() -> PathBuf {
    // Unlike Electron dev override, production never elevates renderer-provided or
    // environment-overridden release roots.
    #[cfg(target_os = "macos")]
    return PathBuf::from("/Library/WePushNext/current");
    #[cfg(target_os = "linux")]
    return PathBuf::from("/opt/wepush-next/current");
    #[cfg(target_os = "windows")]
    return PathBuf::from(
        std::env::var_os("ProgramFiles").unwrap_or_else(|| "C:\\Program Files".into()),
    )
    .join("WePush Next")
    .join("current");
}

fn installed_plugin_tool(action: &str) -> Result<PathBuf, String> {
    if !matches!(action, "stage" | "activate" | "rollback") {
        return Err("未知插件操作".into());
    }
    #[cfg(target_os = "windows")]
    let ext = "ps1";
    #[cfg(not(target_os = "windows"))]
    let ext = "sh";
    let root = installed_release();
    let script = root.join("plugins").join(format!("{action}.{ext}"));
    let path = script
        .canonicalize()
        .map_err(|_| "未找到系统 Service 插件工具，请先安装官方系统后端发行包")?;
    if !path.is_file() {
        return Err("未找到系统 Service 插件工具".into());
    }
    #[cfg(unix)]
    {
        use std::os::unix::fs::MetadataExt;
        let install_base = root.parent().ok_or("无效系统安装目录")?;
        if !path.starts_with(install_base) {
            return Err("拒绝运行安装目录之外的管理员插件工具".into());
        }
        // The tool and its parents must be in the administrator-owned installation,
        // not a portable profile or a user-controlled script.
        for ancestor in path.ancestors() {
            let info = fs::metadata(ancestor).map_err(|_| "无法验证插件工具权限")?;
            if info.uid() != 0 || info.mode() & 0o022 != 0 {
                return Err("插件工具安装目录权限不安全，请重新安装官方系统 Service".into());
            }
        }
    }
    #[cfg(target_os = "windows")]
    {
        let install_base = root
            .parent()
            .ok_or("无效系统安装目录")?
            .canonicalize()
            .map_err(|_| "无法验证系统安装目录")?;
        if !path.starts_with(install_base) {
            return Err("拒绝运行安装目录之外的管理员插件工具".into());
        }
        // Windows PowerShell 5 may reject the extended-length prefix returned
        // by canonicalize(); use the known Program Files path after verification.
        return Ok(script);
    }
    #[cfg(not(target_os = "windows"))]
    Ok(path)
}

fn plugin_run(action: &str, value: &str) -> Result<(bool, String), String> {
    let script = installed_plugin_tool(action)?;
    #[cfg(target_os = "macos")]
    let mut command = {
        let body = format!(
            "/usr/bin/env -i PATH=/usr/bin:/bin:/usr/sbin:/sbin {} {}",
            shell_quote(script.to_str().ok_or("无效插件工具路径")?),
            shell_quote(value)
        );
        let source = format!(
            "do shell script \"{}\" with administrator privileges",
            body.replace('\\', "\\\\").replace('"', "\\\"")
        );
        let mut c = Command::new("/usr/bin/osascript");
        c.args(["-e", &source]);
        c
    };
    #[cfg(target_os = "linux")]
    let mut command = {
        let mut c = Command::new("/usr/bin/pkexec");
        c.arg("/usr/bin/env")
            .arg("-i")
            .arg("PATH=/usr/bin:/bin:/usr/sbin:/sbin")
            .arg(&script)
            .arg(value);
        c
    };
    #[cfg(target_os = "windows")]
    {
        use base64::{engine::general_purpose::STANDARD, Engine};
        // No writable shell script is executed as Administrator; the fixed command
        // is encoded as UTF-16 rather than interpolated into Start-Process arguments.
        let output = tempfile::NamedTempFile::new().map_err(|_| "无法创建插件工具输出")?;
        let output_path = output.path().to_str().ok_or("无效输出路径")?;
        let parameter = if action == "stage" { "Package" } else { "Name" };
        let encoded = STANDARD.encode(format!(
            "$ErrorActionPreference='Stop'; Remove-Item Env:WEPUSH_PLUGIN_ROOT,Env:WEPUSH_SKIP_SERVICE_CONTROL -ErrorAction SilentlyContinue; try {{ & {} -{} {} *>&1 | Out-File -LiteralPath {} -Encoding utf8; if (-not $?) {{ exit 1 }}; exit 0 }} catch {{ $_ | Out-File -LiteralPath {} -Encoding utf8; exit 1 }}",
            ps_quote(script.to_str().ok_or("无效插件工具路径")?), parameter, ps_quote(value),
            ps_quote(output_path), ps_quote(output_path)).encode_utf16().flat_map(u16::to_le_bytes).collect::<Vec<_>>());
        let bootstrap = format!("$ErrorActionPreference='Stop'; $p=Start-Process -FilePath {} -Verb RunAs -ArgumentList @('-NoProfile','-NonInteractive','-ExecutionPolicy','Bypass','-EncodedCommand','{encoded}') -Wait -PassThru; exit $p.ExitCode", ps_quote(windows_system("WindowsPowerShell\\v1.0\\powershell.exe").to_str().ok_or("无效 PowerShell 路径")?));
        let mut c = Command::new(windows_system("WindowsPowerShell\\v1.0\\powershell.exe"));
        c.args(["-NoProfile", "-NonInteractive", "-Command", &bootstrap]);
        let (ok, stdout, stderr) = run(&mut c, Duration::from_secs(120))?;
        let captured =
            read_bounded(fs::File::open(output.path()).map_err(|_| "无法读取插件输出")?)?;
        return Ok((
            ok,
            if captured.is_empty() {
                format!("{stdout}\n{stderr}").trim().to_owned()
            } else {
                captured.trim_start_matches('\u{feff}').to_owned()
            },
        ));
    }
    #[cfg(not(target_os = "windows"))]
    {
        let (ok, stdout, stderr) = run(&mut command, Duration::from_secs(120))?;
        Ok((ok, format!("{stdout}\n{stderr}").trim().to_owned()))
    }
}

fn plugin_action(app: &AppHandle, action: &str, args: &Value) -> Result<Value, String> {
    let value;
    let _snapshot;
    if action == "stage" {
        let selection = app
            .dialog()
            .file()
            .set_title("选择已签名 Provider 插件")
            .add_filter("Signed Provider plugin", &["zip"])
            .blocking_pick_file();
        let Some(selection) = selection else {
            return Ok(fail("已取消选择"));
        };
        let path = selection.into_path().map_err(|_| "仅支持本机插件文件")?;
        if !path.is_file() || path.extension().and_then(|e| e.to_str()) != Some("zip") {
            return Ok(fail("请选择已签名的 ZIP 插件文件"));
        }
        // The official verifier must see the same bytes as the staging copy.
        // Snapshot the chosen archive in a private temporary directory first.
        const MAX_PLUGIN_SIZE: u64 = 512 * 1024 * 1024;
        let original = fs::File::open(&path).map_err(|_| "无法读取所选插件")?;
        let metadata = original.metadata().map_err(|_| "无法检查插件文件")?;
        if !metadata.is_file() || metadata.len() > MAX_PLUGIN_SIZE {
            return Ok(fail("插件文件超过 512 MiB 限制或不是普通文件"));
        }
        let snapshot = tempfile::Builder::new()
            .prefix("wepush-provider-")
            .tempdir()
            .map_err(|_| "无法创建私有插件暂存目录")?;
        let copied = snapshot.path().join("plugin.zip");
        let mut destination = fs::OpenOptions::new()
            .write(true)
            .create_new(true)
            .open(&copied)
            .map_err(|_| "无法创建插件暂存文件")?;
        if std::io::copy(&mut original.take(MAX_PLUGIN_SIZE + 1), &mut destination)
            .map_err(|_| "无法复制插件暂存文件")?
            > MAX_PLUGIN_SIZE
        {
            return Ok(fail("插件文件超过 512 MiB 限制"));
        }
        drop(destination);
        value = copied.to_str().ok_or("无效插件路径")?.to_owned();
        _snapshot = Some(snapshot);
    } else {
        _snapshot = None;
        value = string_arg(args, "name")?.to_owned();
        if !valid_plugin_name(&value) {
            return Ok(fail("无效的插件文件名"));
        }
    }
    if !confirm(app, "系统 Service 插件管理", "将使用系统安装目录中的官方插件工具，需要管理员授权。暂存时会检查插件签名；启用或回滚时会重启系统 Agent。是否继续？") {
        return Ok(fail("已取消操作"));
    }
    let (ok, output) = match plugin_run(action, &value) {
        Ok(r) => r,
        Err(e) => return Ok(fail(e)),
    };
    if action == "stage" && ok {
        let Some(name) = staged_name(&output) else {
            return Ok(result(
                false,
                "插件工具未返回已验证的规范文件名，请检查暂存状态",
                output,
            ));
        };
        return Ok(
            json!({"ok": true,"message": "已验证签名并暂存插件","output": output, "name": name}),
        );
    }
    Ok(result(
        ok,
        if output.is_empty() {
            if ok {
                "操作完成"
            } else {
                "插件工具执行失败"
            }
            .into()
        } else {
            output.clone()
        },
        output,
    ))
}

fn valid_ai_connection(target: &str, service: &str, workspace: &str) -> bool {
    if !matches!(target, "codex" | "skill" | "generic")
        || workspace.is_empty()
        || workspace.len() > 128
        || !workspace
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b"_-".contains(&b))
    {
        return false;
    }
    if service.len() > 2048 {
        return false;
    }
    let Ok(url) = url::Url::parse(service) else {
        return false;
    };
    if !url.username().is_empty()
        || url.password().is_some()
        || url.query().is_some()
        || url.fragment().is_some()
    {
        return false;
    }
    match url.scheme() {
        "https" => url.host().is_some(),
        "http" => matches!(url.host_str(), Some("localhost" | "127.0.0.1" | "[::1]")),
        _ => false,
    }
}

fn node_candidates() -> Vec<PathBuf> {
    let mut paths = Vec::new();
    #[cfg(unix)]
    paths.extend(
        [
            "/opt/homebrew/bin/node",
            "/usr/local/bin/node",
            "/usr/bin/node",
        ]
        .into_iter()
        .map(PathBuf::from),
    );
    #[cfg(target_os = "windows")]
    if let Some(programs) = std::env::var_os("ProgramFiles") {
        paths.push(PathBuf::from(programs).join("nodejs/node.exe"));
    }
    #[cfg(target_os = "windows")]
    let executable = "node.exe";
    #[cfg(not(target_os = "windows"))]
    let executable = "node";
    if let Some(path) = std::env::var_os("PATH") {
        paths.extend(
            std::env::split_paths(&path)
                .filter(|p| p.is_absolute())
                .map(|p| p.join(executable)),
        );
    }
    paths
}
fn node_version_supported(output: &str) -> bool {
    output
        .trim()
        .strip_prefix('v')
        .and_then(|v| v.split('.').next())
        .and_then(|v| v.parse::<u16>().ok())
        .is_some_and(|v| v >= 24)
}
fn configure_node(command: &mut Command) -> &mut Command {
    // The installer has no reason to learn credentials or run ambient loader hooks.
    command
        .env_remove("NODE_OPTIONS")
        .env_remove("NODE_PATH")
        .env_remove("ELECTRON_RUN_AS_NODE")
        .env_remove("WEPUSH_API_TOKEN")
}
fn find_node() -> Option<PathBuf> {
    for p in node_candidates() {
        let Ok(p) = p.canonicalize() else {
            continue;
        };
        if !p.is_file() {
            continue;
        }
        let mut command = Command::new(&p);
        configure_node(&mut command).arg("--version");
        if let Ok((true, version, _)) = run(&mut command, Duration::from_secs(3)) {
            if node_version_supported(&version) {
                return Some(p);
            }
        }
    }
    None
}
fn ai_install(app: &AppHandle, args: &Value) -> Result<Value, String> {
    let target = string_arg(args, "target")?;
    let service = string_arg(args, "url")?;
    let workspace = string_arg(args, "workspace")?;
    if !valid_ai_connection(target, service, workspace) {
        return Ok(fail(
            "无效的 AI 接入参数：远端 Service 必须使用 HTTPS，HTTP 仅允许本机回环地址",
        ));
    }
    let Some(node) = find_node() else {
        return Ok(fail("AI MCP / Skill 需要 Node.js 24 或更新版本。请从 https://nodejs.org/ 安装 Node.js 24 LTS 后重新启动 WePush Next；推送与便携后端不依赖 Node.js。"));
    };
    let resource = crate::resource_root(app).join("ai/wepush-ai.mjs");
    #[cfg(debug_assertions)]
    let resource = if resource.is_file() {
        resource
    } else {
        PathBuf::from(env!("CARGO_MANIFEST_DIR"))
            .join("../../../packages/ai-integration/dist/wepush-ai.mjs")
    };
    if !resource.is_file() {
        return Ok(fail("未找到内置 AI 安装器，请重新安装完整官方桌面发行包"));
    }
    if !confirm(app, "安装 WePush AI 接入", "安装器将创建或更新 WePush 管理的 MCP/Skill 文件；Codex 目标会备份并修改 Codex 配置。不会传递或写入 API Token。是否继续？") { return Ok(fail("已取消操作")); }
    let mut command = Command::new(node);
    configure_node(&mut command).arg(resource).args([
        "install",
        "--target",
        target,
        "--url",
        service,
        "--workspace",
        workspace,
    ]);
    let (ok, stdout, stderr) = match run(&mut command, Duration::from_secs(30)) {
        Ok(r) => r,
        Err(e) => return Ok(fail(e)),
    };
    if !ok {
        return Ok(fail(if stderr.is_empty() {
            "AI 安装器执行失败".to_owned()
        } else {
            stderr
        }));
    }
    let installed: Value = serde_json::from_str(&stdout).map_err(|_| "AI 安装器返回格式无效")?;
    if installed.get("ok").and_then(Value::as_bool) != Some(true) {
        return Ok(fail("AI 安装器没有确认安装成功"));
    }
    let mut paths = ["destination", "configPath", "backup"]
        .into_iter()
        .filter_map(|key| installed.get(key).and_then(Value::as_str))
        .map(str::to_owned)
        .collect::<Vec<_>>();
    if target == "generic" {
        let config = installed
            .get("mcpConfig")
            .ok_or("AI 安装器未提供 MCP 配置")?;
        let serialized = serde_json::to_string_pretty(config).map_err(|_| "无法生成 MCP 配置")?;
        if let Some(path) = app
            .dialog()
            .file()
            .set_title("导出 MCP 配置")
            .set_file_name("wepush-mcp.json")
            .add_filter("MCP JSON", &["json"])
            .blocking_save_file()
        {
            let path = path.into_path().map_err(|_| "仅支持本机文件")?;
            // Never truncate an existing config or follow a symlink. The generic
            // installer has already written a managed mcp.json as a fallback.
            let mut out = fs::OpenOptions::new();
            out.write(true).create_new(true);
            #[cfg(unix)]
            {
                use std::os::unix::fs::OpenOptionsExt;
                out.mode(0o600);
            }
            use std::io::Write;
            match out
                .open(&path)
                .and_then(|mut f| writeln!(f, "{serialized}"))
            {
                Ok(()) => paths.push(path.display().to_string()),
                Err(_) => {
                    return Ok(result(
                        false,
                        "AI 接入文件已生成，但导出失败；请选择新的文件名",
                        format!("{}\n{serialized}", paths.join("\n")),
                    ))
                }
            }
        }
        paths.push(serialized);
    }
    Ok(result(
        true,
        installed
            .get("message")
            .and_then(Value::as_str)
            .unwrap_or("AI 接入已安装"),
        paths.join("\n"),
    ))
}

pub async fn dispatch(app: &AppHandle, command: &str, args: Value) -> Result<Value, String> {
    let app = app.clone();
    let command = command.to_owned();
    tauri::async_runtime::spawn_blocking(move || {
        let _guard = NATIVE_OPERATION
            .try_lock()
            .map_err(|_| "另一项本机操作正在进行，请稍后重试")?;
        match command.as_str() {
            "token.load" => token_load(&app),
            "token.save" => token_save(&app, string_arg(&args, "token")?),
            "token.clear" => token_clear(&app),
            "ai.install" => ai_install(&app, &args),
            "plugins.selectAndStage" => plugin_action(&app, "stage", &args),
            "plugins.activate" => plugin_action(&app, "activate", &args),
            "plugins.rollback" => plugin_action(&app, "rollback", &args),
            _ => Err("未知本机操作".into()),
        }
    })
    .await
    .map_err(|_| "本机操作未完成".to_owned())?
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn token_never_enters_profile_and_vault_errors_fail_closed() {
        let root = tempfile::tempdir().unwrap();
        let marker = root.path().join("token-in-keyring");
        let entry =
            keyring::Entry::new_with_credential(Box::new(keyring::mock::MockCredential::default()));
        let mock: &keyring::mock::MockCredential = entry.get_credential().downcast_ref().unwrap();
        mock.set_error(keyring::Error::NoEntry);
        assert!(persist_token(&marker, &entry, "synthetic-token").is_err());
        assert!(!marker.exists());
        persist_token(&marker, &entry, "synthetic-token").unwrap();
        assert_eq!(entry.get_password().unwrap(), "synthetic-token");
        assert!(!fs::read_to_string(&marker)
            .unwrap()
            .contains("synthetic-token"));
        mock.set_error(keyring::Error::NoEntry);
        assert!(persist_token(&marker, &entry, "new-synthetic-token").is_err());
        assert_eq!(entry.get_password().unwrap(), "synthetic-token");
        assert!(marker.exists());
        entry.delete_credential().unwrap();
        assert!(matches!(entry.get_password(), Err(keyring::Error::NoEntry)));
    }
    #[test]
    fn plugin_names_are_canonical_not_paths_or_globs() {
        assert!(valid_plugin_name("wepush-sms-1.2.3.zip"));
        for bad in [
            "../a.zip", "a/b.zip", "a\\b.zip", "-x*?.zip", "a.zip\n", ".zip", ".a.zip", "foo.ps1",
            "",
        ] {
            assert!(!valid_plugin_name(bad), "{bad}");
        }
        assert_eq!(
            staged_name("checksum\nVerified signature and staged abc.zip"),
            Some("abc.zip")
        );
        assert_eq!(
            staged_name("Verified signature and staged ../abc.zip"),
            None
        );
    }
    #[test]
    fn connection_and_runtime_constraints() {
        assert!(valid_ai_connection(
            "codex",
            "http://127.0.0.1:18990",
            "ws_default"
        ));
        assert!(valid_ai_connection(
            "generic",
            "http://[::1]:18990",
            "ws_default"
        ));
        assert!(valid_ai_connection(
            "skill",
            "https://example.invalid",
            "ws_default"
        ));
        for bad in [
            "http://example.invalid",
            "file:///tmp/a",
            "https://a:b@example.invalid",
            "https://example.invalid?token=x",
            "https://example.invalid#key",
        ] {
            assert!(!valid_ai_connection("codex", bad, "ws_default"));
        }
        assert!(!valid_ai_connection(
            "exec",
            "https://example.invalid",
            "ws_default"
        ));
        assert!(!valid_ai_connection(
            "codex",
            "https://example.invalid",
            "bad workspace"
        ));
        assert!(node_version_supported("v24.1.0"));
        assert!(!node_version_supported("v22.1.0"));
    }
}
