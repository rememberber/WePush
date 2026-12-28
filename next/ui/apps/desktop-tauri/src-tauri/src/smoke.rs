//! Native smoke is available only with an explicit isolated OS temp profile.
//! It never connects to an already-running Service or performs a live send.
use crate::{DesktopState, VERSION};
use serde_json::{json, Value};
use std::{path::Path, time::Duration};
use tauri::{AppHandle, Manager};

fn free_ports() -> bool {
    [18990, 19090]
        .iter()
        .all(|p| !crate::portable::port_occupied(*p))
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
async fn probe_webview(app: &AppHandle) -> Result<(), String> {
    let state = app.state::<DesktopState>();
    // Exercise the actual WebView's native API transport and deny direct
    // Service network access via CSP. No credentials or live data are sent.
    let window = app
        .get_webview_window("main")
        .ok_or("Fixture renderer missing")?;
    window
        .eval(
            r#"Promise.all([
       fetch('http://127.0.0.1:18990/api/v1/system/info').then(()=>false,()=>true),
       window.wepushDesktop.connection.state().then(s=>window.wepushDesktop.connection.test(s.revision))
      ])
      .then(([blocked,broker]) => {
        if (!blocked) throw Error('Direct WebView API unexpectedly allowed');
        return window.__TAURI_INTERNALS__.invoke('desktop_smoke_probe', {version:broker.version});
      })
      .catch(e => console.error('Isolated WebView broker probe', e));"#,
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
        return Err("Actual WebView native broker/CSP check failed".into());
    }
    Ok(())
}

// Lite is a remote client, so no Java backend belongs in its package. Use a
// short-lived, read-only loopback stub rather than a user's running Service.
async fn lite_business(app: &AppHandle) -> Result<(), String> {
    use std::io::{Read, Write};
    use std::sync::{
        atomic::{AtomicBool, Ordering},
        Arc,
    };
    let state = app.state::<DesktopState>();
    if state.portable.portable_status().await["available"] != false || !free_ports() {
        return Err("Lite package unexpectedly includes backend or ports occupied".into());
    }
    let listener = std::net::TcpListener::bind(("127.0.0.1", 18990))
        .map_err(|_| "Refusing to use an existing local Service")?;
    listener.set_nonblocking(true).map_err(|e| e.to_string())?;
    let stop = Arc::new(AtomicBool::new(false));
    let worker_stop = stop.clone();
    let worker = std::thread::spawn(move || {
        let deadline = std::time::Instant::now() + Duration::from_secs(25);
        while !worker_stop.load(Ordering::SeqCst) && std::time::Instant::now() < deadline {
            match listener.accept() {
                Ok((mut stream, _)) => {
                    let _ = stream.set_read_timeout(Some(Duration::from_millis(250)));
                    let _ = stream.set_write_timeout(Some(Duration::from_millis(250)));
                    let mut request = [0_u8; 4096];
                    if let Ok(n) = stream.read(&mut request) {
                        let incoming = String::from_utf8_lossy(&request[..n]);
                        let first = incoming.lines().next().unwrap_or("");
                        let (status, body) = if first.starts_with("GET /api/v1/system/info ") {
                            (
                                "200 OK",
                                json!({"product":"WePush Next","version":VERSION,
                                "mode":"standalone","serverTime":"2026-12-01T00:00:00Z"})
                                .to_string(),
                            )
                        } else if first.starts_with("GET /api/v1/session ") {
                            (
                                "200 OK",
                                json!({"securityEnabled":false,"systemAdministrator":true,
                                "principalId":"synthetic","tokenId":null,"workspaces":[]})
                                .to_string(),
                            )
                        } else if first.starts_with("OPTIONS ") {
                            ("204 No Content", String::new())
                        } else {
                            ("404 Not Found", "{}".into())
                        };
                        let reply = format!("HTTP/1.1 {status}\r\nContent-Type: application/json\r\nContent-Length: {}\r\nAccess-Control-Allow-Origin: *\r\nAccess-Control-Allow-Methods: GET, OPTIONS\r\nAccess-Control-Allow-Private-Network: true\r\nConnection: close\r\n\r\n{body}", body.len());
                        let _ = stream.write_all(reply.as_bytes());
                    }
                }
                Err(error) if error.kind() == std::io::ErrorKind::WouldBlock => {
                    std::thread::sleep(Duration::from_millis(20));
                }
                Err(_) => break,
            }
        }
    });
    let outcome = probe_webview(app).await;
    stop.store(true, Ordering::SeqCst);
    worker.join().map_err(|_| "Lite fixture thread failed")?;
    if !free_ports() || state.portable.portable_status().await["owned"] == true {
        return Err("Lite fixture did not release isolated ports".into());
    }
    outcome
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
    probe_webview(app).await?;
    let client = reqwest::Client::builder()
        .no_proxy()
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
                || run["state"] != "SUCCEEDED"
                || run["counters"]["succeeded"] != 2
                || run["counters"]["total"] != 2
                || run["counters"]["failed"] != 0
                || run["counters"]["unknown"] != 0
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
    let items = get(&format!("{ws}/runs/{run_id}/items?limit=2")).await?;
    let rows = items["items"].as_array().ok_or("Fixture results missing")?;
    if rows.len() != 2
        || items["page"]["hasMore"] != false
        || rows.iter().any(|v| {
            v["state"] != "SUCCEEDED"
                || v["submissionStatus"] != "VALIDATED"
                || v["deliveryStatus"] != "NOT_APPLICABLE"
                || v["receiptReference"] != ""
        })
        || rows[0]["itemId"] == rows[1]["itemId"]
        || !rows.iter().any(|v| v["itemId"] == "fixture_1")
        || !rows.iter().any(|v| v["itemId"] == "fixture_2")
    {
        return Err("Dry Run result pagination/classification mismatch".into());
    }
    let stopped = p.stop().await?;
    if stopped["ok"] != true || !free_ports() {
        return Err("Owned backend failed to release ports".into());
    }
    if get("/api/v1/system/info").await.is_ok() {
        return Err("Closed fixture unexpectedly responded after shutdown".into());
    }
    let started = p.start(None).await?;
    if started["ok"] != true || p.portable_status().await["owned"] != true {
        return Err("Owned backend restart failed".into());
    }
    let replay = request(
        &client,
        reqwest::Method::POST,
        &format!("{ws}/jobs/{}/runs", id(&job)?),
        Some(json!({"dryRun":true,"reason":"tauri-native-smoke"})),
        Some(&key),
    )
    .await?;
    if id(&replay)? != run_id {
        return Err("Restart replay did not preserve the original idempotency key".into());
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
        lite_business(&app).await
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
    let report = json!({"ok":outcome.is_ok(),"edition":mode,"version":VERSION,"rendererReady":true,"webviewServiceReachable":state.smoke_webview_ok.load(std::sync::atomic::Ordering::SeqCst),"dryRunItems":if mode=="full"&&outcome.is_ok(){2}else{0},"persistedAfterRestart":mode=="full"&&outcome.is_ok(),"disconnectRecovery":mode=="full"&&outcome.is_ok(),"liteRemoteFixture":mode=="lite"&&outcome.is_ok(),"realDispatches":0,"error":outcome.as_ref().err()});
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
