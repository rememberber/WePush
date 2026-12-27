//! Native, desktop-owned portable backend. Never signals processes discovered by port/PID.
use serde_json::{json, Value};
use std::{
    fs::{self, File, OpenOptions},
    io::{Read, Seek, SeekFrom, Write},
    path::{Path, PathBuf},
    process::Stdio,
    sync::{Arc, Mutex as StdMutex},
    time::Duration,
};
use tauri::{AppHandle, Manager};
use tokio::{
    io::{AsyncRead, AsyncReadExt, AsyncWriteExt},
    process::{Child, Command},
    sync::Mutex,
    time::{sleep, timeout},
};

const PORTS: [u16; 2] = [18990, 19090];
const MAX_LOG: u64 = 5 * 1024 * 1024;
const MARKER: &str = "portable-control-stdin.version";
const JAR: &str = "lib/wepush-next-service.jar";
fn result(ok: bool, msg: impl Into<String>) -> Value {
    json!({"ok":ok,"message":msg.into(),"output":""})
}
fn backend_problem(root: &Path) -> Result<(), String> {
    if !root.join(JAR).is_file() {
        return Err("请选择官方完整后端发行包解压目录（缺少 lib/wepush-next-service.jar）".into());
    }
    if fs::read_to_string(root.join(MARKER))
        .unwrap_or_default()
        .trim()
        != "1"
    {
        return Err("后端不支持安全关停，请选择新版官方完整后端包".into());
    }
    Ok(())
}
fn env_allowed(key: &str) -> bool {
    let s = key.to_ascii_uppercase();
    !["WEPUSH_", "SPRING_", "SERVER_", "MANAGEMENT_"]
        .iter()
        .any(|p| s.starts_with(p))
        && ![
            "JAVA_TOOL_OPTIONS",
            "JDK_JAVA_OPTIONS",
            "_JAVA_OPTIONS",
            "CLASSPATH",
        ]
        .contains(&s.as_str())
}
fn scrub(cmd: &mut Command) {
    #[cfg(windows)]
    cmd.creation_flags(0x08000000); // CREATE_NO_WINDOW
    for (k, _) in std::env::vars_os() {
        if !env_allowed(&k.to_string_lossy()) {
            cmd.env_remove(k);
        }
    }
}
/// Windows can retransmit an empty loopback SYN beyond a 500ms probe timeout.
/// Use the OS TCP listener table (including IPv6/wildcard listeners) rather
/// than treating such a timeout as proof that a process owns the port.
/// No process IDs are used, no processes are signalled, and only port numbers
/// are read from a bounded OS snapshot. If queries fail, fall back fail-closed.
#[cfg(windows)]
fn windows_listener(port: u16) -> Option<bool> {
    use std::mem::{offset_of, size_of};
    use windows_sys::Win32::NetworkManagement::IpHelper::{
        GetExtendedTcpTable, MIB_TCP6ROW_OWNER_PID, MIB_TCPROW_OWNER_PID,
        TCP_TABLE_OWNER_PID_LISTENER,
    };
    use windows_sys::Win32::Networking::WinSock::{AF_INET, AF_INET6};
    fn table(af: u32, row_bytes: usize, port_bytes: usize, port: u16) -> Option<bool> {
        const INSUFFICIENT_BUFFER: u32 = 122;
        const MAX_BYTES: u32 = 16 * 1024 * 1024;
        let mut needed = 0u32;
        // SAFETY: null output is the documented size query; needed is writable.
        let status = unsafe {
            GetExtendedTcpTable(
                std::ptr::null_mut(),
                &mut needed,
                0,
                af,
                TCP_TABLE_OWNER_PID_LISTENER,
                0,
            )
        };
        if status != 0 && status != INSUFFICIENT_BUFFER {
            return None;
        }
        let stride = row_bytes / size_of::<u32>();
        let col = port_bytes / size_of::<u32>();
        if stride == 0 || col >= stride {
            return None;
        }
        for _ in 0..4 {
            if !(4..=MAX_BYTES).contains(&needed) {
                return None;
            }
            // Aligned u32 storage covers the DWORD count and DWORD row data.
            let mut words = vec![0u32; needed.div_ceil(4) as usize];
            let mut bytes = (words.len() * 4) as u32;
            // SAFETY: contiguous aligned writable buffer, capacity given in bytes.
            let status = unsafe {
                GetExtendedTcpTable(
                    words.as_mut_ptr().cast(),
                    &mut bytes,
                    0,
                    af,
                    TCP_TABLE_OWNER_PID_LISTENER,
                    0,
                )
            };
            if status == INSUFFICIENT_BUFFER {
                needed = bytes;
                continue;
            }
            if status != 0 {
                return None;
            }
            let count = words[0] as usize;
            let limit = count.checked_mul(stride)?.checked_add(1)?;
            if limit > words.len() || limit.checked_mul(4)? > bytes as usize {
                return None;
            }
            return Some(
                (0..count).any(|i| u16::from_be(words[1 + i * stride + col] as u16) == port),
            );
        }
        None
    }
    let ipv4 = table(
        AF_INET as u32,
        size_of::<MIB_TCPROW_OWNER_PID>(),
        offset_of!(MIB_TCPROW_OWNER_PID, dwLocalPort),
        port,
    );
    let ipv6 = table(
        AF_INET6 as u32,
        size_of::<MIB_TCP6ROW_OWNER_PID>(),
        offset_of!(MIB_TCP6ROW_OWNER_PID, dwLocalPort),
        port,
    );
    match (ipv4, ipv6) {
        (Some(true), _) | (_, Some(true)) => Some(true),
        (Some(false), Some(false)) => Some(false),
        _ => None,
    }
}
pub(crate) fn port_occupied(port: u16) -> bool {
    #[cfg(windows)]
    if let Some(listening) = windows_listener(port) {
        return listening;
    }
    // Avoid bind-based false conflicts from TIME_WAIT after a clean restart.
    // Any error except connection refused fails closed.
    let target = std::net::SocketAddr::from(([127, 0, 0, 1], port));
    match std::net::TcpStream::connect_timeout(&target, Duration::from_millis(500)) {
        Ok(_) => true,
        Err(e) => e.kind() != std::io::ErrorKind::ConnectionRefused,
    }
}
async fn occupied(port: u16) -> bool {
    port_occupied(port)
}

struct State {
    child: Option<Child>,
    phase: &'static str,
    detail: String,
}
pub struct PortableManager {
    state_root: PathBuf,
    bundled: PathBuf,
    state: Mutex<State>,
    operation: Mutex<()>,
}
impl PortableManager {
    pub fn new(app: AppHandle) -> Self {
        let profile = app
            .path()
            .app_data_dir()
            .expect("app data directory unavailable");
        Self::with_profile(app, profile)
    }
    pub fn with_profile(app: AppHandle, profile: PathBuf) -> Self {
        let bundled = crate::resource_root(&app).join("backend");
        Self {
            state_root: profile,
            bundled,
            state: Mutex::new(State {
                child: None,
                phase: "stopped",
                detail: String::new(),
            }),
            operation: Mutex::new(()),
        }
    }
    pub fn state_root(&self) -> PathBuf {
        self.state_root.clone()
    }
    pub fn data_root(&self) -> PathBuf {
        self.state_root.join("portable-service")
    }
    pub fn log_path(&self) -> PathBuf {
        self.data_root().join("service.log")
    }
    fn selection_path(&self) -> PathBuf {
        self.state_root.join("portable-service-root.json")
    }
    pub fn root(&self) -> Option<PathBuf> {
        match fs::read(self.selection_path()) {
            Ok(bytes) => {
                let saved: Value = serde_json::from_slice(&bytes).ok()?;
                if saved["preferred"].as_bool().unwrap_or(false) {
                    let root = PathBuf::from(saved["root"].as_str()?);
                    return backend_problem(&root).is_ok().then_some(root);
                }
                if backend_problem(&self.bundled).is_ok() {
                    return Some(self.bundled.clone());
                }
                let root = PathBuf::from(saved["root"].as_str()?);
                backend_problem(&root).is_ok().then_some(root)
            }
            Err(e) if e.kind() == std::io::ErrorKind::NotFound => backend_problem(&self.bundled)
                .is_ok()
                .then_some(self.bundled.clone()),
            Err(_) => None,
        }
    }
    pub fn preferred_root(&self) -> Option<PathBuf> {
        let v: Value = serde_json::from_slice(&fs::read(self.selection_path()).ok()?).ok()?;
        if v["preferred"].as_bool()? {
            Some(PathBuf::from(v["root"].as_str()?))
        } else {
            None
        }
    }
    pub fn backend_version(&self) -> Option<String> {
        let v: Value = serde_json::from_slice(
            &fs::read(self.state_root.join("portable-service-version.json")).ok()?,
        )
        .ok()?;
        if self.root()? == PathBuf::from(v["root"].as_str()?) {
            Some(v["version"].as_str()?.to_owned())
        } else {
            None
        }
    }
    fn reap(state: &mut State) {
        if let Some(child) = state.child.as_mut() {
            match child.try_wait() {
                Ok(Some(status)) => {
                    state.child = None;
                    state.phase = "stopped";
                    state.detail = format!("Service 已退出（{status}）");
                }
                Err(e) => {
                    state.detail = format!("无法读取 Service 状态：{e}");
                }
                _ => {}
            }
        }
    }
    pub async fn idle(&self) -> bool {
        let Ok(_op) = self.operation.try_lock() else {
            return false;
        };
        let mut state = self.state.lock().await;
        Self::reap(&mut state);
        state.child.is_none()
    }
    pub async fn is_owned_or_busy(&self) -> bool {
        !self.idle().await
    }
    pub async fn ensure_idle(&self) -> Result<(), String> {
        if !self.idle().await {
            return Err("请先停止便携式 Service".into());
        }
        if occupied(PORTS[0]).await || occupied(PORTS[1]).await {
            return Err("端口被占用，请先停止相关服务；不会停止其他进程".into());
        }
        Ok(())
    }
    fn persist_root(&self, root: Option<PathBuf>) -> Result<(), String> {
        if let Some(root) = root {
            backend_problem(&root)?;
            private_dir(&self.state_root)?;
            private_json(
                &self.selection_path(),
                &json!({"root":root,"preferred":true}),
            )
        } else {
            match fs::remove_file(self.selection_path()) {
                Ok(()) => Ok(()),
                Err(e) if e.kind() == std::io::ErrorKind::NotFound => Ok(()),
                Err(e) => Err(e.to_string()),
            }
        }
    }
    pub async fn set_preferred_root(&self, root: Option<PathBuf>) -> Result<(), String> {
        let _op = self
            .operation
            .try_lock()
            .map_err(|_| "Service 正在处理操作".to_string())?;
        let mut state = self.state.lock().await;
        Self::reap(&mut state);
        if state.child.is_some() {
            return Err("请先停止便携式 Service".into());
        }
        self.persist_root(root)
    }
    pub async fn select_root(&self, root: String) -> Result<Value, String> {
        let path = fs::canonicalize(root).map_err(|e| e.to_string())?;
        let _op = self
            .operation
            .try_lock()
            .map_err(|_| "Service 正在处理操作".to_string())?;
        let mut state = self.state.lock().await;
        Self::reap(&mut state);
        if state.child.is_some() {
            return Ok(result(false, "请先停止便携式 Service。"));
        }
        if self.data_root().join("wepush-next.db").exists() {
            return Ok(result(
                false,
                "已有数据，请通过后端升级功能备份并验证新版本。",
            ));
        }
        self.persist_root(Some(path))?;
        Ok(result(true, "已选择后端发行包。"))
    }
    pub async fn select_portable(&self, root: String) -> Result<Value, String> {
        self.select_root(root).await
    }
    pub async fn ports(&self) -> Value {
        let mut state = self.state.lock().await;
        Self::reap(&mut state);
        json!([{"port":PORTS[0],"occupied":occupied(PORTS[0]).await,"owned":state.child.is_some()},
               {"port":PORTS[1],"occupied":occupied(PORTS[1]).await,"owned":state.child.is_some()}])
    }
    pub async fn portable_status(&self) -> Value {
        let mut s = self.state.lock().await;
        Self::reap(&mut s);
        let root = self.root();
        let detail = if !s.detail.is_empty() {
            s.detail.clone()
        } else if root.is_some() {
            format!(
                "便携式后端已准备好。数据目录：{}",
                self.data_root().display()
            )
        } else {
            "请选择新版官方完整后端包，或安装包含后端的 Desktop 发行版。".into()
        };
        json!({"available":root.is_some(),"owned":s.child.is_some(),"root":root,"running":s.phase=="running"&&s.child.is_some(),"phase":s.phase,"detail":detail})
    }
    pub async fn status(&self) -> Value {
        let mut s = self.system_status().await;
        let p = self.portable_status().await;
        s["systemRunning"] = s["running"].clone();
        s["running"] = json!(
            s["running"].as_bool().unwrap_or(false) || p["running"].as_bool().unwrap_or(false)
        );
        if p["owned"].as_bool().unwrap_or(false) || !s["installed"].as_bool().unwrap_or(false) {
            s["detail"] = p["detail"].clone()
        }
        s["portable"] = p;
        s
    }
    pub async fn start(&self, path: Option<String>) -> Result<Value, String> {
        if let Some(path) = path {
            let selected = self.select_root(path).await?;
            if selected["ok"] != true {
                return Ok(selected);
            }
        }
        let _op = self
            .operation
            .try_lock()
            .map_err(|_| "Service 正在处理另一项操作".to_string())?;
        {
            let mut s = self.state.lock().await;
            Self::reap(&mut s);
            if s.child.is_some() {
                return Ok(result(
                    s.phase == "running",
                    "便携式 Service 已在运行或正在退出。",
                ));
            }
            s.phase = "starting";
            s.detail = String::new();
        }
        let r = self.launch().await;
        if !matches!(&r,Ok(v) if v["ok"]==true) {
            let mut s = self.state.lock().await;
            Self::reap(&mut s);
            if s.child.is_none() {
                s.phase = "stopped"
            }
            s.detail = match &r {
                Ok(v) => v["message"].as_str().unwrap_or("启动失败").into(),
                Err(e) => e.clone(),
            };
        }
        r
    }
    async fn launch(&self) -> Result<Value, String> {
        let root = self.root().ok_or("未找到兼容的后端发行包")?;
        if occupied(PORTS[0]).await || occupied(PORTS[1]).await {
            return Ok(result(
                false,
                "18990 或 19090 端口已被占用，不会停止其他进程。",
            ));
        }
        let java =
            root.join("runtime")
                .join("bin")
                .join(if cfg!(windows) { "java.exe" } else { "java" });
        let java = if java.is_file() {
            java
        } else {
            PathBuf::from("java")
        };
        let mut check = Command::new(&java);
        scrub(&mut check);
        check.arg("-version").kill_on_drop(true);
        let output = timeout(Duration::from_secs(10), check.output())
            .await
            .map_err(|_| "Java 版本检测超时")?
            .map_err(|e| e.to_string())?;
        let version = String::from_utf8_lossy(&output.stderr);
        if !output.status.success()
            || version
                .split("\"")
                .nth(1)
                .and_then(|v| v.split('.').next())
                .and_then(|v| v.parse::<u32>().ok())
                .unwrap_or(0)
                < 25
        {
            return Ok(result(
                false,
                "需要 Java 25 或更新版本，推荐包含 runtime 的官方发行包。",
            ));
        }
        let data = self.data_root();
        private_dir(&data)?;
        let log = Arc::new(StdMutex::new(RotatingLog::new(self.log_path())?));
        let mut cmd = Command::new(java);
        scrub(&mut cmd);
        cmd.args(["--enable-native-access=ALL-UNNAMED", "-jar"])
            .arg(root.join(JAR))
            .current_dir(&data)
            .env("WEPUSH_MODE", "standalone")
            .env("WEPUSH_BIND_ADDRESS", "127.0.0.1")
            .env("WEPUSH_PORT", "18990")
            .env("WEPUSH_AGENT_GRPC_ADDRESS", "127.0.0.1")
            .env("WEPUSH_AGENT_GRPC_PORT", "19090")
            .env("WEPUSH_DATABASE_KIND", "sqlite")
            .env("WEPUSH_DATABASE_PATH", data.join("wepush-next.db"))
            .env(
                "WEPUSH_MASTER_KEY_PATH",
                data.join("secrets/master-key.json"),
            )
            .env("WEPUSH_ARTIFACT_ROOT", data.join("artifacts"))
            .env("WEPUSH_AGENT_CA_KEY_PATH", data.join("agent-ca/ca-key.pem"))
            .env(
                "WEPUSH_AGENT_CA_CERTIFICATE_PATH",
                data.join("agent-ca/ca-certificate.pem"),
            )
            .env("WEPUSH_PORTABLE_CONTROL_STDIN", "true")
            .stdin(Stdio::piped())
            .stdout(Stdio::piped())
            .stderr(Stdio::piped());
        if root.join("web/index.html").is_file() {
            let uri = tauri::Url::from_directory_path(root.join("web"))
                .map_err(|_| "Web 资源路径无效")?;
            cmd.env("WEPUSH_WEB_ROOT", uri.as_str());
        }
        let client = reqwest::Client::builder()
            .no_proxy()
            .redirect(reqwest::redirect::Policy::none())
            .timeout(Duration::from_millis(500))
            .build()
            .map_err(|e| e.to_string())?;
        // Recheck immediately before spawn; checking Java startup can take time.
        if occupied(PORTS[0]).await || occupied(PORTS[1]).await {
            return Ok(result(
                false,
                "18990 或 19090 端口已被占用，不会停止其他进程。",
            ));
        }
        let mut child = cmd.spawn().map_err(|e| e.to_string())?;
        if let Some(out) = child.stdout.take() {
            tokio::spawn(drain(out, log.clone()));
        }
        if let Some(out) = child.stderr.take() {
            tokio::spawn(drain(out, log));
        }
        self.state.lock().await.child = Some(child);
        for _ in 0..100 {
            {
                let mut s = self.state.lock().await;
                Self::reap(&mut s);
                if s.child.is_none() {
                    return Ok(result(false, "Service 提前退出，请查看日志。"));
                }
            }
            if let Ok(r) = client
                .get("http://127.0.0.1:18990/api/v1/system/info")
                .send()
                .await
            {
                if r.status().is_success() {
                    if let Some(v) = bounded_info(r).await {
                        if v["product"] == "WePush Next"
                            && v["mode"]
                                .as_str()
                                .map(|m| m.eq_ignore_ascii_case("standalone"))
                                .unwrap_or(false)
                        {
                            let mut s = self.state.lock().await;
                            Self::reap(&mut s);
                            if s.child.is_some() {
                                s.phase = "running";
                                if let Some(version) = v["version"].as_str().filter(|v| {
                                    let fields: Vec<_> = v.split('.').collect();
                                    fields.len() == 3
                                        && fields.iter().all(|p| {
                                            !p.is_empty() && p.bytes().all(|b| b.is_ascii_digit())
                                        })
                                }) {
                                    let _ = private_json(
                                        &self.state_root.join("portable-service-version.json"),
                                        &json!({"root":root,"version":version}),
                                    );
                                }
                                return Ok(result(true, "便携式 Service 已就绪，无需管理员权限。"));
                            }
                        }
                    }
                }
            }
            sleep(Duration::from_millis(250)).await;
        }
        let stopped = self.stop_owned().await?;
        Ok(result(
            false,
            if stopped["ok"] == true {
                "Service 未能及时就绪，请检查日志或端口。"
            } else {
                "Service 未能及时就绪，且尚未完成关停，请检查日志。"
            },
        ))
    }
    async fn stop_owned(&self) -> Result<Value, String> {
        let stdin = {
            let mut s = self.state.lock().await;
            Self::reap(&mut s);
            if s.child.is_none() {
                return Ok(result(true, "便携式 Service 未运行。"));
            }
            s.phase = "stopping";
            s.child.as_mut().and_then(|c| c.stdin.take())
        };
        if let Some(mut pipe) = stdin {
            let _ = timeout(Duration::from_secs(3), pipe.write_all(b"shutdown\n")).await;
            drop(pipe);
        }
        for _ in 0..160 {
            {
                let mut s = self.state.lock().await;
                Self::reap(&mut s);
                if s.child.is_none() {
                    s.detail.clear();
                    return Ok(result(true, "便携式 Service 已停止。"));
                }
            }
            sleep(Duration::from_millis(250)).await;
        }
        Ok(result(
            false,
            "Service 仍在关闭中，不会强制终止正在处理的任务。",
        ))
    }
    pub async fn stop(&self) -> Result<Value, String> {
        let _op = self
            .operation
            .try_lock()
            .map_err(|_| "Service 正在处理另一项操作，请稍后重试".to_string())?;
        self.stop_owned().await
    }
    pub async fn shutdown(&self) -> Result<Value, String> {
        let _op = self.operation.lock().await;
        self.stop_owned().await
    }
    pub async fn diagnostics(&self) -> Value {
        let status = self.status().await;
        let root = self.root();
        let output = json!({"status":status,"releaseRoot":root,"ports":self.ports().await,"dataRoot":self.data_root(),"logPath":self.log_path()});
        json!({"ok":status["running"],"message":"本机诊断已完成（不含 Token 和 Secret）","output":serde_json::to_string_pretty(&output).unwrap_or_default()})
    }
    pub async fn logs(&self) -> Value {
        if self.portable_status().await["owned"] != true
            && self.system_status().await["installed"] == true
        {
            #[cfg(target_os = "macos")]
            let (ok, output) = (
                true,
                tail_paths(&[
                    PathBuf::from("/Library/Logs/WePushNext/service.log"),
                    PathBuf::from("/Library/Logs/WePushNext/service-error.log"),
                ]),
            );
            #[cfg(windows)]
            let (ok,output)=run("powershell.exe",&["-NoProfile","-NonInteractive","-Command","Get-ChildItem -LiteralPath (Join-Path $env:ProgramData 'WePush Next/logs') -Filter 'WePushNextService*' -File -ErrorAction SilentlyContinue | Sort-Object LastWriteTime | Select-Object -Last 3 | ForEach-Object {Get-Content -LiteralPath $_.FullName -Tail 120}"]).await;
            #[cfg(not(any(target_os = "macos", windows)))]
            let (ok, output) = run(
                "journalctl",
                &[
                    "--unit=wepush-next-service.service",
                    "--lines=200",
                    "--no-pager",
                ],
            )
            .await;
            return json!({"ok":ok,"message":"最近系统后端日志","output":output});
        }
        let output = tail_paths(&[
            self.log_path().with_extension("log.2"),
            self.log_path().with_extension("log.1"),
            self.log_path(),
        ]);
        json!({"ok":true,"message":"最近便携式后端日志","output":output})
    }
    pub async fn system_status(&self) -> Value {
        #[cfg(target_os = "macos")]
        let (ok, out) = run(
            "/bin/launchctl",
            &["print", "system/com.fangxuele.wepush-next.service"],
        )
        .await;
        #[cfg(target_os = "macos")]
        let (installed, running) = (
            ok || Path::new("/Library/LaunchDaemons/com.fangxuele.wepush-next.service.plist")
                .is_file(),
            ok && out.contains("state = running"),
        );
        #[cfg(target_os="windows")]
        let (ok,out)=run("powershell.exe",&["-NoProfile","-NonInteractive","-Command","$s=Get-Service -Name 'WePushNextService' -ErrorAction SilentlyContinue;if($s){$s.Status.ToString()}else{'MISSING'}"]).await;
        #[cfg(target_os = "windows")]
        let (installed, running) = (ok && out.trim() != "MISSING", ok && out.trim() == "Running");
        #[cfg(not(any(target_os = "macos", target_os = "windows")))]
        let (ok, out) = run(
            "systemctl",
            &[
                "show",
                "wepush-next-service.service",
                "--property=LoadState,ActiveState,SubState",
                "--no-pager",
            ],
        )
        .await;
        #[cfg(not(any(target_os = "macos", target_os = "windows")))]
        let (installed, running) = (
            ok && out.contains("LoadState=loaded"),
            ok && out.contains("ActiveState=active"),
        );
        json!({"installed":installed,"running":running,"platform":if cfg!(target_os="macos"){"darwin"}else if cfg!(windows){"win32"}else{"linux"},"detail":if installed{if running{"系统 Service 运行中"}else{"系统 Service 未运行"}}else{"系统 Service 未安装"}})
    }
    pub async fn system_start(&self) -> Result<Value, String> {
        self.control_system(true).await
    }
    pub async fn system_stop(&self) -> Result<Value, String> {
        self.control_system(false).await
    }
    async fn control_system(&self, start: bool) -> Result<Value, String> {
        let _op = self
            .operation
            .try_lock()
            .map_err(|_| "Service 正在处理另一项操作".to_string())?;
        {
            let mut s = self.state.lock().await;
            Self::reap(&mut s);
            if s.child.is_some() {
                return Ok(result(false, "请先停止便携式 Service。"));
            }
        }
        let status = self.system_status().await;
        if status["installed"] != true {
            return Ok(result(false, "系统 Service 未安装。"));
        }
        if start
            && status["running"] != true
            && (occupied(PORTS[0]).await || occupied(PORTS[1]).await)
        {
            return Ok(result(false, "端口被占用，不会停止其他进程。"));
        }
        #[cfg(target_os="macos")]
        let (ok,out)=run("/usr/bin/osascript",&["-e",if start{"do shell script \"/bin/launchctl enable system/com.fangxuele.wepush-next.service && /bin/launchctl kickstart system/com.fangxuele.wepush-next.service\" with administrator privileges"}else{"do shell script \"/bin/launchctl disable system/com.fangxuele.wepush-next.service && /bin/launchctl kill TERM system/com.fangxuele.wepush-next.service\" with administrator privileges"}]).await;
        #[cfg(windows)]
        let (ok,out)=run("powershell.exe",&["-NoProfile","-NonInteractive","-Command",if start{"Start-Process powershell.exe -Verb RunAs -Wait -ArgumentList '-NoProfile -NonInteractive -Command Start-Service -Name WePushNextService -ErrorAction Stop'"}else{"Start-Process powershell.exe -Verb RunAs -Wait -ArgumentList '-NoProfile -NonInteractive -Command Stop-Service -Name WePushNextService -ErrorAction Stop'"}]).await;
        #[cfg(not(any(target_os = "macos", windows)))]
        let (ok, out) = run(
            "pkexec",
            &[
                "systemctl",
                if start { "start" } else { "stop" },
                "wepush-next-service.service",
            ],
        )
        .await;
        let verified = self.system_status().await["running"].as_bool() == Some(start);
        Ok(
            json!({"ok":ok&&verified,"message":if ok&&verified{"操作完成"}else{"系统服务未达到预期状态，请检查权限或日志"},"output":out}),
        )
    }
}
async fn bounded_info(mut response: reqwest::Response) -> Option<Value> {
    const LIMIT: usize = 64 * 1024;
    if response.content_length().is_some_and(|n| n > LIMIT as u64) {
        return None;
    }
    let mut bytes = Vec::new();
    while let Some(chunk) = response.chunk().await.ok()? {
        if bytes.len() + chunk.len() > LIMIT {
            return None;
        }
        bytes.extend_from_slice(&chunk);
    }
    serde_json::from_slice(&bytes).ok()
}
fn tail_paths(paths: &[PathBuf]) -> String {
    let mut output = String::new();
    for path in paths {
        if let Ok(mut f) = File::open(path) {
            let size = f.metadata().map(|m| m.len()).unwrap_or(0);
            let _ = f.seek(SeekFrom::Start(size.saturating_sub(64 * 1024)));
            let mut data = Vec::new();
            let _ = f.take(64 * 1024).read_to_end(&mut data);
            output.push_str(&String::from_utf8_lossy(&data));
        }
    }
    output
}
async fn run(bin: &str, args: &[&str]) -> (bool, String) {
    let mut cmd = Command::new(bin);
    #[cfg(windows)]
    cmd.creation_flags(0x08000000);
    cmd.args(args).kill_on_drop(true);
    match timeout(Duration::from_secs(60), cmd.output()).await {
        Ok(Ok(o)) => (
            o.status.success(),
            String::from_utf8_lossy(&[o.stdout, o.stderr].concat())
                .chars()
                .take(16384)
                .collect(),
        ),
        Ok(Err(e)) => (false, e.to_string()),
        Err(_) => (false, "系统操作超时".into()),
    }
}
fn private_dir(path: &Path) -> Result<(), String> {
    let mut builder = fs::DirBuilder::new();
    builder.recursive(true);
    #[cfg(unix)]
    {
        use std::os::unix::fs::DirBuilderExt;
        builder.mode(0o700);
    }
    builder.create(path).map_err(|e| e.to_string())
}
fn private_open(path: &Path) -> std::io::Result<File> {
    let mut opts = OpenOptions::new();
    opts.create(true).append(true);
    #[cfg(unix)]
    {
        use std::os::unix::fs::OpenOptionsExt;
        opts.mode(0o600);
    }
    opts.open(path)
}
fn private_json(path: &Path, v: &Value) -> Result<(), String> {
    let temp = path.with_extension("json.new");
    let mut opts = OpenOptions::new();
    opts.write(true).create_new(true);
    #[cfg(unix)]
    {
        use std::os::unix::fs::OpenOptionsExt;
        opts.mode(0o600);
    }
    let _ = fs::remove_file(&temp);
    let mut file = opts.open(&temp).map_err(|e| e.to_string())?;
    file.write_all(&serde_json::to_vec(v).map_err(|e| e.to_string())?)
        .map_err(|e| e.to_string())?;
    file.sync_all().map_err(|e| e.to_string())?;
    drop(file);
    fs::rename(temp, path).map_err(|e| e.to_string())
}
struct RotatingLog {
    path: PathBuf,
    file: Option<File>,
    size: u64,
}
impl RotatingLog {
    fn new(path: PathBuf) -> Result<Self, String> {
        let f = private_open(&path).map_err(|e| e.to_string())?;
        let size = f.metadata().map_err(|e| e.to_string())?.len();
        Ok(Self {
            path,
            file: Some(f),
            size,
        })
    }
    fn rotate(&mut self) -> std::io::Result<()> {
        self.file.take();
        let suffix = |n| self.path.with_extension(format!("log.{n}"));
        let _ = fs::remove_file(suffix(3));
        for n in (1..=2).rev() {
            if suffix(n).exists() {
                fs::rename(suffix(n), suffix(n + 1))?
            }
        }
        if self.path.exists() {
            fs::rename(&self.path, suffix(1))?
        }
        self.file = Some(private_open(&self.path)?);
        self.size = 0;
        Ok(())
    }
    fn write(&mut self, mut data: &[u8]) -> std::io::Result<()> {
        while !data.is_empty() {
            if self.file.is_none() || self.size >= MAX_LOG {
                self.rotate()?
            }
            let n = data.len().min((MAX_LOG - self.size) as usize);
            self.file.as_mut().unwrap().write_all(&data[..n])?;
            self.size += n as u64;
            data = &data[n..];
        }
        Ok(())
    }
}
async fn drain<R: AsyncRead + Unpin>(mut reader: R, log: Arc<StdMutex<RotatingLog>>) {
    let mut buf = [0u8; 4096];
    while let Ok(n) = reader.read(&mut buf).await {
        if n == 0 {
            break;
        }
        if let Ok(mut l) = log.lock() {
            let _ = l.write(&buf[..n]);
        }
    }
}
#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn strips_inherited_server_env() {
        for key in [
            "wepush_token",
            "SPRING_CONFIG_LOCATION",
            "server_port",
            "MANAGEMENT_PORT",
            "JAVA_TOOL_OPTIONS",
            "JDK_JAVA_OPTIONS",
            "_JAVA_OPTIONS",
            "CLASSPATH",
        ] {
            assert!(!env_allowed(key));
        }
        assert!(env_allowed("PATH"));
        assert!(env_allowed("HOME"));
    }
    #[test]
    fn rejects_missing_or_legacy_package() {
        let tmp = tempfile::tempdir().unwrap();
        assert!(backend_problem(tmp.path()).is_err());
        fs::create_dir_all(tmp.path().join("lib")).unwrap();
        fs::write(tmp.path().join(JAR), b"test fixture").unwrap();
        assert!(backend_problem(tmp.path()).is_err());
        fs::write(tmp.path().join(MARKER), b"1\n").unwrap();
        assert!(backend_problem(tmp.path()).is_ok());
    }
    #[test]
    fn rotates_bounded_logs() {
        let tmp = tempfile::tempdir().unwrap();
        let path = tmp.path().join("service.log");
        let mut log = RotatingLog::new(path.clone()).unwrap();
        let data = vec![b'x'; MAX_LOG as usize + 16];
        for _ in 0..5 {
            log.write(&data).unwrap();
        }
        drop(log);
        assert_eq!(fs::metadata(&path).unwrap().len(), 80);
        for n in 1..=3 {
            assert_eq!(
                fs::metadata(path.with_extension(format!("log.{n}")))
                    .unwrap()
                    .len(),
                MAX_LOG
            );
        }
        assert!(!path.with_extension("log.4").exists());
    }
    #[test]
    fn preferred_root_does_not_fall_back_to_bundled() {
        let tmp = tempfile::tempdir().unwrap();
        let bundled = tmp.path().join("bundled");
        fs::create_dir_all(bundled.join("lib")).unwrap();
        fs::write(bundled.join(JAR), b"fixture").unwrap();
        fs::write(bundled.join(MARKER), b"1").unwrap();
        let manager = PortableManager {
            state_root: tmp.path().to_owned(),
            bundled: bundled.clone(),
            state: Mutex::new(State {
                child: None,
                phase: "stopped",
                detail: String::new(),
            }),
            operation: Mutex::new(()),
        };
        assert_eq!(manager.root(), Some(bundled));
        private_json(
            &manager.selection_path(),
            &json!({"root":tmp.path().join("unavailable-upgraded-root"),"preferred":true}),
        )
        .unwrap();
        assert!(manager.root().is_none());
    }
    #[cfg(unix)]
    #[tokio::test]
    async fn graceful_shutdown_targets_only_owned_child() {
        let tmp = tempfile::tempdir().unwrap();
        let child = Command::new("/bin/sh")
            .args(["-c", "IFS= read -r line; test \"$line\" = shutdown"])
            .stdin(Stdio::piped())
            .spawn()
            .unwrap();
        let manager = PortableManager {
            state_root: tmp.path().to_owned(),
            bundled: tmp.path().join("missing"),
            state: Mutex::new(State {
                child: Some(child),
                phase: "running",
                detail: String::new(),
            }),
            operation: Mutex::new(()),
        };
        assert!(manager.portable_status().await["owned"] == true);
        assert!(manager.stop().await.unwrap()["ok"] == true);
        assert!(manager.portable_status().await["owned"] == false);
        assert!(manager.stop().await.unwrap()["ok"] == true);
    }
    #[tokio::test]
    async fn detects_bound_ports_without_signalling() {
        let listener = std::net::TcpListener::bind(("127.0.0.1", 0)).unwrap();
        let port = listener.local_addr().unwrap().port();
        assert!(occupied(port).await);
        drop(listener);
        // A released port must not be reported occupied solely due to TCP retry
        // timing, particularly on Windows where a refusal can exceed 500ms.
        assert!(!occupied(port).await);
        #[cfg(windows)]
        {
            let wildcard = std::net::TcpListener::bind(("0.0.0.0", 0)).unwrap();
            let port = wildcard.local_addr().unwrap().port();
            assert_eq!(windows_listener(port), Some(true));
            drop(wildcard);
            assert_eq!(windows_listener(port), Some(false));
        }
    }
}
