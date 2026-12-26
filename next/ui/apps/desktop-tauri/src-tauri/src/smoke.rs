//! Native smoke is available only with an explicit isolated OS temp profile.
//! It never connects to an already-running Service or performs a live send.
use crate::{DesktopState, VERSION};
use serde_json::{json, Value};
use std::{
    net::{SocketAddr, TcpStream},
    path::Path,
    time::Duration,
};
use tauri::{AppHandle, Manager};

fn free_ports() -> bool {
    [18990, 19090].iter().all(|p| {
        TcpStream::connect_timeout(
            &SocketAddr::from(([127, 0, 0, 1], *p)),
            Duration::from_millis(250),
        )
        .is_err()
    })
}
async fn request(
    client: &reqwest::Client,
    method: reqwest::Method,
    path: &str,
    body: Option<Value>,
    key: Option<&str>,
) -> Result<Value, String> {
    if !path.starts_with("/api/v1/") {
        return Err("invalid smoke API path".into());
    }
    let mut req = client.request(method, format!("http://127.0.0.1:18990{path}"));
    if let Some(v) = body {
        req = req.json(&v)
    }
    if let Some(k) = key {
        req = req.header("Idempotency-Key", k)
    }
    let res = req
        .send()
        .await
        .map_err(|e| format!("smoke API connection: {e}"))?;
    if !res.status().is_success() {
        return Err(format!("smoke API {path}: HTTP {}", res.status()));
    }
    res.json().await.map_err(|e| e.to_string())
}
fn id(v: &Value) -> Result<String, String> {
    v["id"]
        .as_str()
        .filter(|s| !s.is_empty())
        .map(str::to_owned)
        .ok_or("missing fixture ID".into())
}
async fn business(app: &AppHandle) -> Result<(), String> {
    let state = app.state::<DesktopState>();
    let p = &state.portable;
    if !free_ports()
        || p.system_status().await["installed"] == true
        || p.portable_status().await["owned"] == true
    {
        return Err(
            "Ports occupied/system Service installed; refusing to use another Service".into(),
        );
    }
    if p.portable_status().await["available"] != true {
        return Err("Bundled backend missing".into());
    }
    let started = p.start(None).await?;
    if started["ok"] != true || p.portable_status().await["owned"] != true {
        return Err(format!(
            "Owned portable startup failed: {}",
            started["message"]
        ));
    }
    // Exercise the actual WebView's CSP, origin, fetch and native IPC, not just
    // Rust HTTP. No data or credentials are sent; only the public fixture version.
    let window = app
        .get_webview_window("main")
        .ok_or("Fixture renderer missing")?;
    window
        .eval(
            r#"fetch('http://127.0.0.1:18990/api/v1/system/info')
      .then(r => { if (!r.ok) throw Error('Fixture request failed'); return r.json(); })
      .then(v => window.__TAURI_INTERNALS__.invoke('desktop_smoke_probe', {version:v.version}))
      .catch(e => console.error('Isolated WebView probe', e));"#,
        )
        .map_err(|e| e.to_string())?;
    for _ in 0..80 {
        if state
            .smoke_webview_ok
            .load(std::sync::atomic::Ordering::SeqCst)
        {
            break;
        }
        tokio::time::sleep(Duration::from_millis(250)).await;
    }
    if !state
        .smoke_webview_ok
        .load(std::sync::atomic::Ordering::SeqCst)
    {
        return Err("Actual WebView could not reach isolated Service (CSP/CORS/IPC)".into());
    }
    let client = reqwest::Client::builder()
        .timeout(Duration::from_secs(10))
        .redirect(reqwest::redirect::Policy::none())
        .build()
        .map_err(|e| e.to_string())?;
    let ws = "/api/v1/workspaces/ws_default";
    let get = |path: &str| {
        let c = client.clone();
        let path = path.to_owned();
        async move { request(&c, reqwest::Method::GET, &path, None, None).await }
    };
    let post = |path: &str, body: Value| {
        let c = client.clone();
        let path = path.to_owned();
        async move { request(&c, reqwest::Method::POST, &path, Some(body), None).await }
    };
    let info = get("/api/v1/system/info").await?;
    if info["version"] != VERSION {
        return Err(format!("Unexpected fixture version {}", info["version"]));
    }
    let providers = get("/api/v1/providers").await?;
    let http = providers
        .as_array()
        .and_then(|rows| rows.iter().find(|v| v["providerId"] == "wepush.http"))
        .ok_or("HTTP provider missing")?;
    let version = http["implementationVersion"]
        .as_str()
        .ok_or("HTTP provider version missing")?;
    let account=post(&format!("{ws}/accounts"),json!({"providerId":"wepush.http","providerVersion":version,"name":"Tauri isolated fixture account","configuration":{"baseUrl":"https://example.invalid","allowPrivateAddresses":false,"auth":{"type":"NONE"}}})).await?;
    let message=post(&format!("{ws}/messages"),json!({"providerId":"wepush.http","providerVersion":version,"name":"Tauri isolated fixture message","content":{"method":"POST","path":"/demo","headers":{"Content-Type":"application/json"},"bodyTemplate":"{\"text\":\"{{text}}\"}"}})).await?;
    let audience=post(&format!("{ws}/audiences"),json!({"name":"Tauri isolated fixture audience","recipients":[{"itemId":"fixture_1","fields":{"text":"alpha"}},{"itemId":"fixture_2","fields":{"text":"beta"}}]})).await?;
    let job=post(&format!("{ws}/jobs"),json!({"name":"Tauri isolated fixture job","accountId":id(&account)?,"messageId":id(&message)?,"audienceId":id(&audience)?,"enabled":true})).await?;
    let key = uuid::Uuid::new_v4().to_string();
    let run = request(
        &client,
        reqwest::Method::POST,
        &format!("{ws}/jobs/{}/runs", id(&job)?),
        Some(json!({"dryRun":true,"reason":"tauri-native-smoke"})),
        Some(&key),
    )
    .await?;
    let run_id = id(&run)?;
    let mut passed = false;
    for _ in 0..120 {
        let run = get(&format!("{ws}/runs/{run_id}")).await?;
        if run["endedAt"].is_string() {
            if run["dryRun"] != true
                || run["counters"]["succeeded"] != 2
                || run["counters"]["total"] != 2
            {
                return Err("Synthetic dry run did not pass both items".into());
            }
            passed = true;
            break;
        }
        tokio::time::sleep(Duration::from_millis(250)).await;
    }
    if !passed {
        return Err("Dry Run fixture timeout".into());
    }
    let stopped = p.stop().await?;
    if stopped["ok"] != true || !free_ports() {
        return Err("Owned backend failed to release ports".into());
    }
    let started = p.start(None).await?;
    if started["ok"] != true || p.portable_status().await["owned"] != true {
        return Err("Owned backend restart failed".into());
    }
    let persisted = get(&format!("{ws}/runs/{run_id}")).await?;
    if persisted["dryRun"] != true || persisted["counters"]["succeeded"] != 2 {
        return Err("Fixture data did not persist".into());
    }
    let stopped = p.stop().await?;
    if stopped["ok"] != true || !free_ports() {
        return Err("Final owned backend shutdown failed".into());
    }
    Ok(())
}

pub async fn run(app: AppHandle, mode: String, profile: std::path::PathBuf) {
    let state = app.state::<DesktopState>();
    let _operation = state.operation.lock().await;
    let outcome = if mode == "full" {
        business(&app).await
    } else if mode == "lite" {
        if state.portable.portable_status().await["available"] == false && free_ports() {
            Ok(())
        } else {
            Err("Lite package unexpectedly includes backend or ports occupied".into())
        }
    } else {
        Err("Invalid smoke mode".into())
    };
    // Always close only the child owned by the fixture, even on failure.
    let shutdown = state.portable.shutdown().await;
    let outcome = outcome.and_then(|_| {
        if shutdown.as_ref().is_ok_and(|x| x["ok"] == true) {
            Ok(())
        } else {
            Err("Fixture child shutdown failed".into())
        }
    });
    let report = json!({"ok":outcome.is_ok(),"edition":mode,"version":VERSION,"rendererReady":true,"webviewServiceReachable":state.smoke_webview_ok.load(std::sync::atomic::Ordering::SeqCst),"dryRunItems":if mode=="full"&&outcome.is_ok(){2}else{0},"persistedAfterRestart":mode=="full"&&outcome.is_ok(),"error":outcome.as_ref().err()});
    let _ = std::fs::write(
        profile.join("native-smoke-result.json"),
        serde_json::to_vec_pretty(&report).unwrap(),
    );
    println!("Native Tauri isolated smoke: {report}");
    // Refuse forced termination of a still-owned backend.
    if shutdown.as_ref().is_ok_and(|x| x["ok"] == true) {
        state
            .exit_allowed
            .store(true, std::sync::atomic::Ordering::SeqCst);
        app.exit(if outcome.is_ok() { 0 } else { 1 });
    }
}
pub fn requested(profile: &Path) -> Option<String> {
    let args: Vec<String> = std::env::args().collect();
    if !args.iter().any(|a| a.starts_with("--wepush-profile-dir=")) {
        return None;
    }
    let mode = args
        .iter()
        .find_map(|a| a.strip_prefix("--wepush-native-smoke="))?;
    if !matches!(mode, "full" | "lite") || profile.join("native-smoke-result.json").exists() {
        return None;
    }
    if std::fs::read_dir(profile).ok()?.next().is_some() {
        return None;
    }
    Some(mode.to_owned())
}
