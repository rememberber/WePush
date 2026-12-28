#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]
mod connection;
mod lifecycle;
mod native;
mod portable;
mod smoke;
mod update;

use serde_json::{json, Value};
use std::{
    path::{Path, PathBuf},
    sync::atomic::{AtomicBool, Ordering},
};
use tauri::{AppHandle, Manager, State, WebviewUrl, WebviewWindow, WebviewWindowBuilder};
use tokio::sync::Mutex;

const VERSION: &str = env!("CARGO_PKG_VERSION");
const PRODUCT: &str = "wepush-next-tauri";
struct DesktopState {
    portable: portable::PortableManager,
    connection: connection::ConnectionManager,
    lifecycle: lifecycle::LifecycleManager,
    updater: update::UpdateManager,
    operation: Mutex<()>,
    exit_allowed: AtomicBool,
    shutdown_started: AtomicBool,
    smoke: Option<(String, PathBuf)>,
    smoke_started: AtomicBool,
    smoke_webview_ok: AtomicBool,
}

fn json_error(message: String) -> Value {
    json!({"ok":false,"message":message,"output":""})
}
fn identity_at(path: &Path) -> bool {
    std::fs::read(path.join("wepush-next-package.json"))
        .ok()
        .and_then(|b| serde_json::from_slice::<Value>(&b).ok())
        .is_some_and(|v| v["product"] == PRODUCT && v["version"] == VERSION)
}

/// Linux portable bundles keep resources beside the binary, not in /usr/lib.
/// Never treat an arbitrary directory as a package without its product marker.
pub fn resource_root(app: &AppHandle) -> PathBuf {
    if let Ok(exe) = std::env::current_exe() {
        if let Some(dir) = exe.parent() {
            if identity_at(dir) {
                return dir.to_owned();
            }
            if let Some(contents) = dir.parent() {
                let candidate = contents.join("Resources");
                if identity_at(&candidate) {
                    return candidate;
                }
            }
        }
    }
    app.path()
        .resource_dir()
        .unwrap_or_else(|_| PathBuf::from("."))
}
fn profile_directory(app: &AppHandle) -> Result<PathBuf, String> {
    // Normal launches always use a distinct Tauri profile. A locally started
    // native smoke fixture may select a private absolute temporary directory.
    if let Some(value) = std::env::args_os()
        .filter_map(|v| v.into_string().ok())
        .find_map(|v| v.strip_prefix("--wepush-profile-dir=").map(str::to_owned))
    {
        let path = PathBuf::from(value);
        let canonical =
            std::fs::canonicalize(&path).map_err(|_| "指定隔离数据目录必须已存在".to_owned())?;
        let temp = std::fs::canonicalize(std::env::temp_dir()).map_err(|e| e.to_string())?;
        if canonical == temp || !canonical.starts_with(&temp) || !canonical.is_dir() {
            return Err("隔离测试目录必须是系统临时目录中的普通独立文件夹".into());
        }
        return Ok(canonical);
    }
    app.path().app_data_dir().map_err(|e| e.to_string())
}
fn external_allowed(url: &url::Url) -> bool {
    url.username().is_empty()
        && url.password().is_none()
        && ((url.scheme() == "https"
            && url.host_str() == Some("github.com")
            && url.port().is_none()
            && (url.path() == "/rememberber/WePush"
                || url.path().starts_with("/rememberber/WePush/")))
            || (url.scheme() == "http"
                && url.host_str() == Some("127.0.0.1")
                && url.port() == Some(18990)
                && url.path() == "/openapi.yaml"))
}
fn local_navigation(url: &url::Url) -> bool {
    url.username().is_empty()
        && url.password().is_none()
        && ((url.scheme() == "tauri" && url.host_str() == Some("localhost"))
            || (matches!(url.scheme(), "http" | "https")
                && url.host_str() == Some("tauri.localhost")))
}
async fn update_command(
    app: &AppHandle,
    state: &DesktopState,
    action: &str,
    args: Value,
) -> Result<Value, String> {
    let manager = state.updater.clone();
    match action {
        "state" => Ok(manager.state()),
        "preferences" => {
            let v = args.get("preferences").cloned().ok_or("更新偏好缺失")?;
            tauri::async_runtime::spawn_blocking(move || manager.preferences(v))
                .await
                .map_err(|e| e.to_string())?
        }
        "check" => tauri::async_runtime::spawn_blocking(move || manager.check())
            .await
            .map_err(|e| e.to_string())?,
        "download" => tauri::async_runtime::spawn_blocking(move || manager.download())
            .await
            .map_err(|e| e.to_string())?,
        "reveal" => {
            let path = manager.reveal_path().ok_or("未下载更新")?;
            let app = app.clone();
            tauri::async_runtime::spawn_blocking(move || native::open_directory(&app, &path))
                .await
                .map_err(|e| e.to_string())??;
            Ok(manager.state())
        }
        "install" => {
            let app_copy = app.clone();
            if !tauri::async_runtime::spawn_blocking(move || {
                native::confirm(
                    &app_copy,
                    "安装已校验的新版",
                    "将停止 Desktop 自己启动的便携后端，备份旧程序并重启。请确认已保存工作。",
                )
            })
            .await
            .map_err(|e| e.to_string())?
            {
                return Ok(manager.state());
            }
            let copy = manager.clone();
            let plan = tauri::async_runtime::spawn_blocking(move || copy.prepare_install())
                .await
                .map_err(|e| e.to_string())??;
            match state.portable.shutdown().await {
                Ok(v) if v["ok"].as_bool() == Some(true) => {}
                _ => {
                    plan.cancel();
                    manager.installation_failed("便携后端未安全停止，已取消更新".into());
                    return Ok(manager.state());
                }
            }
            if let Err(e) = plan.launch() {
                plan.cancel();
                manager.installation_failed(e);
                return Ok(manager.state());
            }
            state.exit_allowed.store(true, Ordering::SeqCst);
            app.exit(0);
            Ok(manager.state())
        }
        _ => Err("未知更新操作".into()),
    }
}
#[tauri::command]
async fn desktop_command(
    window: WebviewWindow,
    app: AppHandle,
    state: State<'_, DesktopState>,
    command: String,
    args: Option<Value>,
) -> Result<Value, String> {
    if window.label() != "main" {
        return Err("未授权窗口".into());
    }
    let args = args.unwrap_or_else(|| json!({}));
    if !args.is_object() || args.to_string().len() > 64 * 1024 {
        return Err("本机操作参数无效".into());
    }
    let (namespace, action) = command.split_once('.').ok_or("未知本机操作")?;
    let read_only = matches!(
        command.as_str(),
        "service.status"
            | "service.logs"
            | "service.diagnose"
            | "updates.state"
            | "lifecycle.state"
            | "connection.state"
    );
    // Serialize mutation of the owned child, portable data, and updater.
    let _guard = if read_only {
        None
    } else {
        Some(
            state
                .operation
                .try_lock()
                .map_err(|_| "另一项本机操作正在进行，请稍后重试".to_owned())?,
        )
    };
    if state.shutdown_started.load(Ordering::SeqCst) && !read_only {
        return Err("Desktop 正在退出".into());
    }
    // Local lifecycle/maintenance commands never act on a remote Service.
    if matches!(namespace, "service" | "lifecycle" | "plugins") && !state.connection.local() {
        return Err("当前连接为远端或未启用；请切换到本机连接才能管理本机后端".into());
    }
    match namespace {
        "connection" => connection::dispatch(&app, &state.connection, action, args).await,
        "service" => {
            let p = &state.portable;
            let result = match action {
                "status" => return Ok(p.status().await),
                "logs" => return Ok(p.logs().await),
                "diagnose" => return Ok(p.diagnostics().await),
                "startPortable" | "start" => {
                    if state.lifecycle.recovery_pending() {
                        Err("上次维护未完成，请先回滚".into())
                    } else if action == "start" && p.system_status().await["installed"] == true {
                        p.system_start().await
                    } else {
                        p.start(None).await
                    }
                }
                "stopPortable" => p.stop().await,
                "stop" => {
                    if p.portable_status().await["owned"] == true {
                        p.stop().await
                    } else {
                        p.system_stop().await
                    }
                }
                "startSystem" => p.system_start().await,
                "stopSystem" => p.system_stop().await,
                "selectPortable" => {
                    if state.lifecycle.recovery_pending() {
                        return Ok(json_error("上次维护未完成，请先回滚".into()));
                    }
                    let copy = app.clone();
                    let selected = tauri::async_runtime::spawn_blocking(move || {
                        native::choose_directory(&copy, "选择已解压的官方 WePush Next 后端发行包")
                    })
                    .await
                    .map_err(|e| e.to_string())??;
                    match selected {
                        Some(path) => p.select_portable(path.to_string_lossy().into_owned()).await,
                        None => Ok(json_error("已取消选择".into())),
                    }
                }
                _ => return Err("未知 Service 操作".into()),
            };
            Ok(result.unwrap_or_else(json_error))
        }
        "lifecycle" => {
            let actual = if action == "preferences" {
                args.get("preferences").cloned().ok_or("生命周期偏好缺失")?
            } else {
                args
            };
            let mut value = state
                .lifecycle
                .dispatch(&app, &state.portable, action, actual)
                .await?;
            if action == "state" {
                value["busy"] = json!(state.operation.try_lock().is_err());
            }
            Ok(value)
        }
        "updates" => update_command(&app, &state, action, args).await,
        // Keyring credentials are write-only to the renderer and only loaded
        // by the authenticated, origin-bound native transport.
        "token" => Err("请通过 Service 连接管理凭据".into()),
        "ai" | "plugins" => native::dispatch(&app, &command, args).await,
        "app" if action == "openExternal" => {
            let raw = args.get("url").and_then(Value::as_str).ok_or("链接缺失")?;
            let url = url::Url::parse(raw).map_err(|_| "无效链接")?;
            if !external_allowed(&url) {
                return Err("不允许打开此链接".into());
            }
            use tauri_plugin_opener::OpenerExt;
            app.opener()
                .open_url(url.as_str(), None::<&str>)
                .map_err(|e| e.to_string())?;
            Ok(Value::Null)
        }
        _ => Err("未知本机操作".into()),
    }
}
#[tauri::command]
fn desktop_ready(window: WebviewWindow, state: State<'_, DesktopState>) -> Result<(), String> {
    if window.label() != "main" {
        return Err("未授权窗口".into());
    }
    state.updater.mark_ready();
    if let Some((mode, profile)) = &state.smoke {
        if !state.smoke_started.swap(true, Ordering::SeqCst) {
            let app = window.app_handle().clone();
            let mode = mode.clone();
            let profile = profile.clone();
            tauri::async_runtime::spawn(smoke::run(app, mode, profile));
        }
    }
    Ok(())
}
// Only explicitly isolated native smoke may attest that WebView's fetch/CORS
// bridge reached its own fixture Service. No production API or filesystem access.
#[tauri::command]
fn desktop_smoke_probe(
    window: WebviewWindow,
    state: State<'_, DesktopState>,
    version: String,
) -> Result<(), String> {
    if window.label() != "main"
        || !state.smoke_started.load(Ordering::SeqCst)
        || !state
            .smoke
            .as_ref()
            .is_some_and(|(mode, _)| matches!(mode.as_str(), "full" | "lite"))
        || version != VERSION
    {
        return Err("无效的隔离测试探针".into());
    }
    state.smoke_webview_ok.store(true, Ordering::SeqCst);
    Ok(())
}
fn main() {
    if update::run_helper_if_requested() {
        return;
    }
    let app = tauri::Builder::default()
        .plugin(tauri_plugin_single_instance::init(|app, _, _| {
            if let Some(w) = app.get_webview_window("main") {
                let _ = w.show();
                let _ = w.set_focus();
            }
        }))
        .plugin(tauri_plugin_dialog::init())
        .plugin(tauri_plugin_opener::init())
        .plugin(tauri_plugin_autostart::Builder::new().build())
        .invoke_handler(tauri::generate_handler![
            desktop_command,
            connection::desktop_api_request,
            connection::desktop_api_cancel,
            desktop_ready,
            desktop_smoke_probe
        ])
        .setup(|app| {
            let profile = profile_directory(app.handle()).map_err(std::io::Error::other)?;
            std::fs::create_dir_all(&profile)?;
            #[cfg(unix)]
            {
                use std::os::unix::fs::PermissionsExt;
                std::fs::set_permissions(&profile, std::fs::Permissions::from_mode(0o700))?;
            }
            let smoke_mode = smoke::requested(&profile).map(|mode| (mode, profile.clone()));
            let portable =
                portable::PortableManager::with_profile(app.handle().clone(), profile.clone());
            let lifecycle = lifecycle::LifecycleManager::new(
                portable.state_root(),
                portable.data_root(),
                VERSION.into(),
            );
            let edition =
                std::fs::read(resource_root(app.handle()).join("wepush-next-package.json"))
                    .ok()
                    .and_then(|bytes| serde_json::from_slice::<Value>(&bytes).ok())
                    .and_then(|value| value["edition"].as_str().map(str::to_owned))
                    .filter(|edition| matches!(edition.as_str(), "full" | "lite"))
                    .unwrap_or_else(|| "unknown".into());
            let connection = connection::ConnectionManager::new(&profile, edition)
                .map_err(std::io::Error::other)?;
            let auto =
                connection.local() && lifecycle.auto_start() && !lifecycle.recovery_pending();
            app.manage(DesktopState {
                portable,
                connection,
                lifecycle,
                updater: update::UpdateManager::new(profile, VERSION.into()),
                operation: Mutex::new(()),
                exit_allowed: AtomicBool::new(false),
                shutdown_started: AtomicBool::new(false),
                smoke: smoke_mode,
                smoke_started: AtomicBool::new(false),
                smoke_webview_ok: AtomicBool::new(false),
            });
            let builder =
                WebviewWindowBuilder::new(app, "main", WebviewUrl::App("index.html".into()))
                    .title("WePush Next")
                    .inner_size(1180.0, 800.0)
                    .min_inner_size(920.0, 640.0)
                    .on_navigation(local_navigation)
                    .on_new_window(|_, _| tauri::webview::NewWindowResponse::Deny);
            #[cfg(target_os = "macos")]
            let builder = builder
                .title_bar_style(tauri::TitleBarStyle::Overlay)
                .hidden_title(true);
            builder.build()?;
            if auto {
                let app = app.handle().clone();
                tauri::async_runtime::spawn(async move {
                    let s = app.state::<DesktopState>();
                    let _lock = s.operation.lock().await;
                    if s.connection.local() {
                        let _ = s.portable.start(None).await;
                    }
                });
            }
            Ok(())
        })
        .build(tauri::generate_context!())
        .expect("构建 WePush Next Tauri 失败");
    app.run(|app, event| {
        if let tauri::RunEvent::ExitRequested { api, .. } = event {
            let s = app.state::<DesktopState>();
            if s.exit_allowed.load(Ordering::SeqCst) {
                return;
            }
            api.prevent_exit();
            if s.shutdown_started.swap(true, Ordering::SeqCst) {
                return;
            }
            let app = app.clone();
            tauri::async_runtime::spawn(async move {
                let state = app.state::<DesktopState>();
                let _lock = state.operation.lock().await;
                match state.portable.shutdown().await {
                    Ok(v) if v["ok"].as_bool() == Some(true) => {
                        state.exit_allowed.store(true, Ordering::SeqCst);
                        app.exit(0);
                    }
                    _ => {
                        state.shutdown_started.store(false, Ordering::SeqCst);
                        let a = app.clone();
                        let _ = tauri::async_runtime::spawn_blocking(move || {
                            native::confirm(
                                &a,
                                "不能安全退出",
                                "便携后端尚未停止，请检查日志后再尝试退出。",
                            )
                        })
                        .await;
                    }
                }
            });
        }
    });
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn local_origin_and_external_allowlist() {
        for s in [
            "tauri://localhost/index.html",
            "http://tauri.localhost/index.html",
            "https://tauri.localhost/",
        ] {
            assert!(local_navigation(&url::Url::parse(s).unwrap()));
        }
        for s in [
            "https://example.invalid",
            "http://tauri.localhost.evil.test",
            "file:///tmp/a",
            "https://github.com/rememberber/WePush",
        ] {
            assert!(!local_navigation(&url::Url::parse(s).unwrap()));
        }
        assert!(external_allowed(
            &url::Url::parse("https://github.com/rememberber/WePush/releases").unwrap()
        ));
        assert!(!external_allowed(
            &url::Url::parse("https://github.com/rememberber/WePush-fake").unwrap()
        ));
        assert!(!external_allowed(
            &url::Url::parse("http://127.0.0.1:18991/openapi.yaml").unwrap()
        ));
    }
}
