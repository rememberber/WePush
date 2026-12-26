//! Offline, checksum-verified portable maintenance. No live Electron profile access.
use crate::native;
use crate::portable::PortableManager;
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use sha2::{Digest, Sha256};
use std::{
    collections::{HashMap, HashSet},
    fs::{self, File, OpenOptions},
    io::{Read, Write},
    path::{Path, PathBuf},
    process::Command,
};
use tauri::AppHandle;
use uuid::Uuid;
const FORMAT: &str = "wepush-next-portable-backup-v1";
type R<T> = Result<T, String>;
fn err(e: impl std::fmt::Display) -> String {
    e.to_string()
}
fn result(ok: bool, msg: impl Into<String>, output: impl Into<String>) -> Value {
    json!({"ok":ok,"message":msg.into(),"output":output.into()})
}
fn pathstr(p: &Path) -> String {
    p.to_string_lossy().into_owned()
}
fn id() -> String {
    Uuid::new_v4().to_string()
}
fn time() -> String {
    chrono::Utc::now().to_rfc3339()
}
fn meta(p: &Path) -> R<fs::Metadata> {
    fs::symlink_metadata(p).map_err(err)
}
fn exists(p: &Path) -> bool {
    fs::symlink_metadata(p).is_ok()
}
fn directory(p: &Path) -> R<()> {
    if !meta(p)?.is_dir() {
        return Err("必须使用普通目录，不能使用链接或特殊文件".into());
    }
    Ok(())
}
fn file(p: &Path) -> R<fs::Metadata> {
    let m = meta(p)?;
    if !m.is_file() {
        return Err("不允许链接或特殊文件".into());
    }
    #[cfg(unix)]
    {
        use std::os::unix::fs::MetadataExt;
        if m.nlink() != 1 {
            return Err("不允许硬链接".into());
        }
    }
    Ok(m)
}
fn private_dir(p: &Path) -> R<()> {
    if exists(p) {
        directory(p)?;
        return Ok(());
    }
    #[cfg(unix)]
    {
        use std::os::unix::fs::DirBuilderExt;
        fs::DirBuilder::new()
            .recursive(true)
            .mode(0o700)
            .create(p)
            .map_err(err)?;
    }
    #[cfg(not(unix))]
    {
        fs::create_dir_all(p).map_err(err)?;
        protect(p, true)?;
    }
    Ok(())
}
#[cfg(not(windows))]
fn protect(_p: &Path, _dir: bool) -> R<()> {
    Ok(())
}
#[cfg(windows)]
fn protect(p: &Path, dir: bool) -> R<()> {
    // Owner-only DACL, with inherited permissions for new files created in a staging directory.
    use std::os::windows::process::CommandExt;
    let powershell =
        PathBuf::from(std::env::var_os("SystemRoot").unwrap_or_else(|| "C:\\Windows".into()))
            .join("System32/WindowsPowerShell/v1.0/powershell.exe");
    let script = r#"$ErrorActionPreference='Stop'; $p=$env:WEPUSH_PRIVATE_PATH; $d=$env:WEPUSH_PRIVATE_DIR -eq '1'; $sid=[System.Security.Principal.WindowsIdentity]::GetCurrent().User; $sec=[System.Security.AccessControl.AccessControlSections]'Access,Owner,Group'; $acl=if($d){[System.IO.Directory]::GetAccessControl($p,$sec)}else{[System.IO.File]::GetAccessControl($p,$sec)}; $flags=if($d){'OICI'}else{''}; $acl.SetSecurityDescriptorSddlForm(('D:P(A;'+$flags+';FA;;;'+$sid.Value+')'),[System.Security.AccessControl.AccessControlSections]::Access); $acl.SetOwner($sid); if($d){[System.IO.Directory]::SetAccessControl($p,$acl)}else{[System.IO.File]::SetAccessControl($p,$acl)}; $a=if($d){[System.IO.Directory]::GetAccessControl($p,$sec)}else{[System.IO.File]::GetAccessControl($p,$sec)}; $r=$a.GetAccessRules($true,$true,[System.Security.Principal.SecurityIdentifier]); if(!$a.AreAccessRulesProtected -or $a.GetOwner([System.Security.Principal.SecurityIdentifier]).Value -ne $sid.Value -or $r.Count -ne 1 -or $r[0].IdentityReference.Value -ne $sid.Value){throw 'Owner-only ACL verification failed'}"#;
    let status = Command::new(powershell)
        .args(["-NoProfile", "-NonInteractive", "-Command", script])
        .env("WEPUSH_PRIVATE_PATH", p)
        .env("WEPUSH_PRIVATE_DIR", if dir { "1" } else { "0" })
        .creation_flags(0x08000000)
        .status()
        .map_err(err)?;
    if !status.success() {
        return Err("无法限制数据访问权限，操作停止".into());
    }
    Ok(())
}
fn create_file(p: &Path) -> R<File> {
    let mut o = OpenOptions::new();
    o.write(true).create_new(true);
    #[cfg(unix)]
    {
        use std::os::unix::fs::OpenOptionsExt;
        o.mode(0o600);
    }
    o.open(p).map_err(err)
}
fn write_new(p: &Path, b: &[u8]) -> R<()> {
    let mut f = create_file(p)?;
    f.write_all(b).map_err(err)?;
    f.sync_all().map_err(err)
}
fn read_small(p: &Path, max: u64) -> R<String> {
    if file(p)?.len() > max {
        return Err("清单过大".into());
    }
    fs::read_to_string(p).map_err(err)
}
fn canon(p: &Path) -> R<PathBuf> {
    directory(p)?;
    p.canonicalize().map_err(err)
}
fn check_rel(p: &str) -> R<()> {
    if p.is_empty() || p.contains('\\') || p.chars().any(|c| c.is_control() || c == ':') {
        return Err("不安全路径".into());
    }
    for s in p.split('/') {
        let base = s.split('.').next().unwrap_or("").to_ascii_uppercase();
        if s.is_empty()
            || s == "."
            || s == ".."
            || s.ends_with('.')
            || s.ends_with(' ')
            || matches!(base.as_str(), "CON" | "PRN" | "AUX" | "NUL")
            || ((base.starts_with("COM") || base.starts_with("LPT"))
                && base.len() == 4
                && matches!(base.as_bytes()[3], b'1'..=b'9'))
        {
            return Err("不安全路径".into());
        }
    }
    Ok(())
}
fn digest(p: &Path) -> R<String> {
    file(p)?;
    let mut f = File::open(p).map_err(err)?;
    let mut h = Sha256::new();
    let mut buffer = [0; 65536];
    loop {
        let n = f.read(&mut buffer).map_err(err)?;
        if n == 0 {
            break;
        }
        h.update(&buffer[..n]);
    }
    Ok(format!("{:x}", h.finalize()))
}
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
struct Entry {
    path: String,
    bytes: u64,
    sha256: String,
}
#[derive(Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct Manifest {
    format: String,
    created_at: String,
    product_version: String,
    files: Vec<Entry>,
}
fn log_path(s: &str) -> bool {
    s == "service.log"
        || s.strip_prefix("service.log.")
            .is_some_and(|v| !v.is_empty() && v.bytes().all(|b| b.is_ascii_digit()))
}
fn inventory(root: &Path, skip_logs: bool) -> R<Vec<Entry>> {
    fn walk(
        dir: &Path,
        prefix: &str,
        skip: bool,
        seen: &mut HashSet<String>,
        out: &mut Vec<Entry>,
    ) -> R<()> {
        for en in fs::read_dir(dir).map_err(err)? {
            let en = en.map_err(err)?;
            let name = en
                .file_name()
                .into_string()
                .map_err(|_| "无效路径编码".to_string())?;
            let rel = format!("{prefix}{name}");
            check_rel(&rel)?;
            if skip && log_path(&rel) {
                continue;
            }
            if !seen.insert(rel.to_lowercase()) {
                return Err("备份中存在大小写冲突".into());
            }
            let p = en.path();
            let m = meta(&p)?;
            if m.is_dir() {
                walk(&p, &format!("{rel}/"), skip, seen, out)?
            } else {
                let m = file(&p)?;
                out.push(Entry {
                    path: rel,
                    bytes: m.len(),
                    sha256: digest(&p)?,
                });
            }
        }
        Ok(())
    }
    directory(root)?;
    let mut out = vec![];
    walk(root, "", skip_logs, &mut HashSet::new(), &mut out)?;
    out.sort_by(|a, b| a.path.cmp(&b.path));
    Ok(out)
}
fn verify(actual: &[Entry], expected: &[Entry], bytes: bool) -> R<()> {
    if actual.len() != expected.len() {
        return Err("备份文件集不一致".into());
    }
    let mut map = HashMap::new();
    for e in expected {
        check_rel(&e.path)?;
        if e.sha256.len() != 64
            || !e
                .sha256
                .bytes()
                .all(|b| b.is_ascii_digit() || matches!(b, b'a'..=b'f'))
            || map.insert(e.path.as_str(), e).is_some()
        {
            return Err("无效备份清单".into());
        }
    }
    for a in actual {
        let e = map.get(a.path.as_str()).ok_or("备份文件集不一致")?;
        if a.sha256 != e.sha256 || (bytes && a.bytes != e.bytes) {
            return Err("备份文件 SHA-256 校验失败".into());
        }
    }
    Ok(())
}
fn copy_entries(source: &Path, dest: &Path, files: &[Entry]) -> R<()> {
    private_dir(dest)?;
    for e in files {
        check_rel(&e.path)?;
        let from = source.join(&e.path);
        let to = dest.join(&e.path);
        file(&from)?;
        private_dir(to.parent().ok_or("无效路径")?)?;
        let mut input = File::open(&from).map_err(err)?;
        let mut output = create_file(&to)?;
        std::io::copy(&mut input, &mut output).map_err(err)?;
        output.sync_all().map_err(err)?;
        if e.path.ends_with("secrets/master-key.json") || e.path.ends_with("agent-ca/ca-key.pem") {
            protect(&to, false)?
        }
    }
    verify(&inventory(dest, false)?, files, true)
}
fn version(s: &str) -> R<[u64; 3]> {
    let s = s.strip_prefix("wepush-next-").unwrap_or(s);
    let parts = s
        .split('.')
        .map(str::parse::<u64>)
        .collect::<Result<Vec<_>, _>>()
        .map_err(|_| "版本无法确认")?;
    parts.try_into().map_err(|_| "版本无法确认".into())
}
fn compatible(from: &str, to: &str) -> R<()> {
    if version(from)? > version(to)? {
        return Err("备份版本高于当前后端版本，请先升级".into());
    }
    Ok(())
}
struct Stage(PathBuf);
impl Drop for Stage {
    fn drop(&mut self) {
        let _ = fs::remove_dir_all(&self.0);
    }
}
fn stage(parent: &Path, name: &str) -> R<Stage> {
    let p = parent.join(format!(".{name}-{}", id()));
    private_dir(&p)?;
    Ok(Stage(p))
}
fn backup(root: &Path, dest: &Path, ver: &str) -> R<PathBuf> {
    private_dir(root)?;
    let root = canon(root)?;
    let dest = canon(dest)?;
    if dest.starts_with(&root) {
        return Err("不能在数据目录内创建备份".into());
    }
    let s = stage(&dest, "wepush-portable-backup")?;
    let f = inventory(&root, true)?;
    copy_entries(&root, &s.0.join("data"), &f)?;
    let m = Manifest {
        format: FORMAT.into(),
        created_at: time(),
        product_version: ver.into(),
        files: f,
    };
    write_new(
        &s.0.join("manifest.json"),
        &serde_json::to_vec_pretty(&m).map_err(err)?,
    )?;
    verify(&inventory(&root, true)?, &m.files, true)?;
    let p = dest.join(format!("wepush-next-portable-{}", id()));
    fs::rename(&s.0, &p).map_err(err)?;
    Ok(p)
}
fn checked_backup(source: &Path, ver: &str) -> R<(PathBuf, Vec<Entry>)> {
    directory(source)?;
    let m: Manifest = serde_json::from_str(&read_small(
        &source.join("manifest.json"),
        64 * 1024 * 1024,
    )?)
    .map_err(err)?;
    if m.format != FORMAT {
        return Err("请选择已校验的官方便携备份目录（不是 Electron 实时数据目录）".into());
    }
    compatible(&m.product_version, ver)?;
    let data = source.join("data");
    verify(&inventory(&data, false)?, &m.files, true)?;
    Ok((data, m.files))
}
fn restore_data(root: &Path, source: &Path, entries: &[Entry]) -> R<Option<PathBuf>> {
    let parent = root.parent().ok_or("无效数据目录")?;
    private_dir(parent)?;
    let parent = canon(parent)?;
    let root = parent.join(root.file_name().ok_or("无效数据目录")?);
    let source = canon(source)?;
    if source.starts_with(&root) || root.starts_with(&source) {
        return Err("备份与数据目录必须独立".into());
    }
    let s = stage(&parent, "wepush-portable-restore")?;
    copy_entries(&source, &s.0, entries)?;
    verify(&inventory(&source, false)?, entries, true)?;
    let recovery = parent.join(format!("portable-service.pre-restore-{}", id()));
    let moved = exists(&root);
    if moved {
        directory(&root)?;
        fs::rename(&root, &recovery).map_err(err)?
    }
    if let Err(e) = fs::rename(&s.0, &root) {
        if moved {
            fs::rename(&recovery, &root)
                .map_err(|e| format!("恢复中断，原数据保留在 {}: {e}", pathstr(&recovery)))?
        }
        return Err(err(e));
    }
    Ok(moved.then_some(recovery))
}
fn restore(root: &Path, source: &Path, ver: &str) -> R<Option<PathBuf>> {
    let (data, entries) = checked_backup(source, ver)?;
    restore_data(root, &data, &entries)
}
fn properties(s: &str) -> R<HashMap<String, String>> {
    let mut m = HashMap::new();
    for l in s.trim_start_matches('\u{feff}').lines() {
        let l = l.trim();
        if l.is_empty() || l.starts_with('#') {
            continue;
        }
        let (k, v) = l.split_once('=').ok_or("无效系统配置")?;
        if k.is_empty()
            || !k.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'_')
            || m.insert(k.into(), v.trim().into()).is_some()
        {
            return Err("无效系统配置".into());
        }
    }
    Ok(m)
}
struct SystemBackup {
    platform: String,
    version: String,
    files: Vec<Entry>,
    service: Vec<Entry>,
}
fn inspect_system(root: &Path) -> R<SystemBackup> {
    directory(root)?;
    let m = properties(&read_small(&root.join("BACKUP-MANIFEST"), 65536)?)?;
    let platform = m.get("platform").ok_or("缺少平台")?.clone();
    if m.get("format").map(String::as_str) != Some("wepush-next-backup-v1")
        || !matches!(platform.as_str(), "macos" | "linux" | "windows")
    {
        return Err("请选择已解压的官方系统备份目录".into());
    }
    let version = m.get("productVersion").ok_or("缺少版本")?.clone();
    let expected = read_small(&root.join("SHA256SUMS"), 128 * 1024 * 1024)?
        .lines()
        .map(|l| {
            let (h, p) = l.split_once("  payload/").ok_or("无效 SHA256SUMS")?;
            Ok(Entry {
                path: p.into(),
                bytes: 0,
                sha256: h.into(),
            })
        })
        .collect::<R<Vec<_>>>()?;
    let files = inventory(&root.join("payload"), false)?;
    verify(&files, &expected, false)?;
    let conf = if platform == "windows" {
        "data/service.env"
    } else {
        "config/service.env"
    };
    let env = properties(&read_small(&root.join("payload").join(conf), 1024 * 1024)?)?;
    for (k, v) in [
        ("WEPUSH_MODE", "standalone"),
        ("WEPUSH_DATABASE_KIND", "sqlite"),
        ("WEPUSH_ARTIFACT_KIND", "local"),
        ("WEPUSH_EXECUTION_MODE", "embedded"),
        ("WEPUSH_BIND_ADDRESS", "127.0.0.1"),
        ("WEPUSH_SECURITY_ENABLED", "false"),
    ] {
        if env.get(k).map(String::as_str).unwrap_or(v) != v {
            return Err("仅支持默认本地 SQLite standalone 备份".into());
        }
    }
    if env
        .get("WEPUSH_MASTER_KEY_BASE64")
        .is_some_and(|v| !v.is_empty())
        || env
            .get("WEPUSH_AGENT_GRPC_TLS_ENABLED")
            .is_some_and(|v| v == "true")
    {
        return Err("外部密钥或 TLS 需要人工迁移".into());
    }
    for (k, v) in [
        ("WEPUSH_DATABASE_PATH", "/service/wepush-next.db"),
        ("WEPUSH_MASTER_KEY_PATH", "/service/secrets/master-key.json"),
        ("WEPUSH_ARTIFACT_ROOT", "/service/artifacts"),
        ("WEPUSH_AGENT_CA_KEY_PATH", "/service/agent-ca/ca-key.pem"),
        (
            "WEPUSH_AGENT_CA_CERTIFICATE_PATH",
            "/service/agent-ca/ca-certificate.pem",
        ),
    ] {
        if !env
            .get(k)
            .is_some_and(|s| s.replace('\\', "/").ends_with(v))
        {
            return Err("非默认数据布局，需要人工迁移".into());
        }
    }
    let service = files
        .iter()
        .filter_map(|e| {
            e.path.strip_prefix("data/service/").map(|p| Entry {
                path: p.into(),
                ..e.clone()
            })
        })
        .collect::<Vec<_>>();
    if !service.iter().any(|e| e.path == "wepush-next.db")
        || !service.iter().any(|e| e.path == "secrets/master-key.json")
        || files.iter().any(|e| e.path.starts_with("data/agent/"))
    {
        return Err("系统备份缺少 SQLite/主密钥或包含独立 Agent".into());
    }
    Ok(SystemBackup {
        platform,
        version,
        files,
        service,
    })
}
fn import_system(root: &Path, source: &Path, ver: &str) -> R<Option<PathBuf>> {
    let s = inspect_system(source)?;
    compatible(&s.version, ver)?;
    restore_data(root, &source.join("payload/data/service"), &s.service)
}
fn export_system(root: &Path, target: &Path, dest: &Path, ver: &str) -> R<PathBuf> {
    let sys = inspect_system(target)?;
    let platform = if cfg!(target_os = "macos") {
        "macos"
    } else if cfg!(windows) {
        "windows"
    } else {
        "linux"
    };
    if sys.platform != platform {
        return Err("仅可生成当前平台恢复包".into());
    }
    compatible(ver, &sys.version)?;
    let files = inventory(root, true)?;
    if !files.iter().any(|e| e.path == "wepush-next.db")
        || !files.iter().any(|e| e.path == "secrets/master-key.json")
    {
        return Err("便携式数据尚未初始化".into());
    }
    let dest = canon(dest)?;
    if dest.starts_with(canon(root)?) || dest.starts_with(canon(target)?) {
        return Err("迁移包不能写入原数据或备份目录".into());
    }
    let s = stage(&dest, "wepush-system-migrate")?;
    let payload = s.0.join("payload");
    copy_entries(
        &target.join("payload"),
        &payload,
        &sys.files
            .into_iter()
            .filter(|e| !e.path.starts_with("data/service/"))
            .collect::<Vec<_>>(),
    )?;
    copy_entries(root, &payload.join("data/service"), &files)?;
    verify(&inventory(root, true)?, &files, true)?;
    inspect_system(target)?;
    let entries = inventory(&payload, false)?;
    write_new(&s.0.join("BACKUP-MANIFEST"),format!("format=wepush-next-backup-v1\nplatform={platform}\nproductVersion={ver}\ncreatedAt={}\ncontents=config,database,master-key,artifacts,agent-identity,journal,outbox,plugins\n",time()).as_bytes())?;
    write_new(
        &s.0.join("SHA256SUMS"),
        entries
            .iter()
            .map(|e| format!("{}  payload/{}\n", e.sha256, e.path))
            .collect::<String>()
            .as_bytes(),
    )?;
    let name = format!(
        "wepush-next-system-migration-{}.{}",
        id(),
        if cfg!(windows) { "zip" } else { "tar.gz" }
    );
    let arc = s.0.join(&name);
    let status = Command::new(if cfg!(windows) { "tar.exe" } else { "tar" })
        .arg(if cfg!(windows) { "-acf" } else { "-czf" })
        .arg(&arc)
        .arg("-C")
        .arg(&s.0)
        .args(["BACKUP-MANIFEST", "SHA256SUMS", "payload"])
        .status()
        .map_err(err)?;
    if !status.success() {
        return Err("生成系统恢复包失败".into());
    }
    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        fs::set_permissions(&arc, fs::Permissions::from_mode(0o600)).map_err(err)?;
    }
    protect(&arc, false)?;
    let out = dest.join(name);
    fs::rename(arc, &out).map_err(err)?;
    Ok(out)
}

#[derive(Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default)]
struct Preferences {
    first_run_complete: bool,
    launch_at_login: bool,
    auto_start_portable: bool,
    backend_version: Option<String>,
}
#[derive(Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct Rollback {
    phase: String,
    root: Option<PathBuf>,
    backup: PathBuf,
    prior_version: String,
}
fn atomic_json<T: Serialize>(p: &Path, v: &T) -> R<()> {
    private_dir(p.parent().ok_or("无效配置目录")?)?;
    let tmp = p.with_extension(id());
    let result = (|| {
        write_new(&tmp, &serde_json::to_vec_pretty(v).map_err(err)?)?;
        fs::rename(&tmp, p).map_err(err)
    })();
    let _ = fs::remove_file(tmp);
    result
}
fn stage_runtime(source: &Path, managed: &Path, ver: &str) -> R<PathBuf> {
    fn copy_tree(root: &Path, source: &Path, dest: &Path) -> R<()> {
        let m = meta(source)?;
        if m.is_dir() {
            private_dir(dest)?;
            for e in fs::read_dir(source).map_err(err)? {
                let e = e.map_err(err)?;
                copy_tree(root, &e.path(), &dest.join(e.file_name()))?
            }
        } else if m.is_file() {
            file(source)?;
            private_dir(dest.parent().ok_or("路径错误")?)?;
            fs::copy(source, dest).map_err(err)?;
            #[cfg(unix)]
            fs::set_permissions(dest, m.permissions()).map_err(err)?;
        } else if m.file_type().is_symlink() {
            let link = fs::read_link(source).map_err(err)?;
            if link.is_absolute() || !source.canonicalize().map_err(err)?.starts_with(root) {
                return Err("后端 Runtime 含外部链接".into());
            }
            #[cfg(unix)]
            std::os::unix::fs::symlink(link, dest).map_err(err)?;
            #[cfg(not(unix))]
            return Err("Windows Runtime 链接不支持".into());
        } else {
            return Err("Runtime 含特殊文件".into());
        }
        Ok(())
    }
    directory(source)?;
    let s = source.canonicalize().map_err(err)?;
    private_dir(managed)?;
    let candidate = stage(managed, &format!("wepush-next-{ver}"))?;
    let runtime = s.join("runtime");
    let jar = s.join("lib/wepush-next-service.jar");
    file(&jar)?;
    if read_small(&s.join("portable-control-stdin.version"), 128)?.trim() != "1" {
        return Err("必须使用支持安全关停的后端".into());
    }
    let java = runtime
        .join("bin")
        .join(if cfg!(windows) { "java.exe" } else { "java" });
    if !java.is_file() {
        return Err("发行包没有平台对应的 Java runtime".into());
    }
    copy_tree(&s, &jar, &candidate.0.join("lib/wepush-next-service.jar"))?;
    copy_tree(
        &s,
        &s.join("portable-control-stdin.version"),
        &candidate.0.join("portable-control-stdin.version"),
    )?;
    copy_tree(
        &runtime.canonicalize().map_err(err)?,
        &runtime,
        &candidate.0.join("runtime"),
    )?;
    let out = managed.join(format!("wepush-next-{ver}-{}", id()));
    fs::rename(&candidate.0, &out).map_err(err)?;
    Ok(out)
}
#[derive(Clone)]
pub struct LifecycleManager {
    root: PathBuf,
    data: PathBuf,
    version: String,
}
impl LifecycleManager {
    pub fn new(state_root: PathBuf, data_root: PathBuf, version: String) -> Self {
        Self {
            root: state_root.join("portable-lifecycle"),
            data: data_root,
            version,
        }
    }
    fn prefs(&self) -> R<Preferences> {
        let p = self.root.join("preferences.json");
        if !exists(&p) {
            return Ok(Preferences::default());
        }
        serde_json::from_str(&read_small(&p, 65536)?).map_err(err)
    }
    pub fn preferences(&self) -> Value {
        serde_json::to_value(self.prefs().unwrap_or_default()).unwrap_or_default()
    }
    pub fn recovery_pending(&self) -> bool {
        match self.record() {
            Ok(Some(r)) => r.phase == "pending",
            Ok(None) => false,
            Err(_) => true,
        }
    }
    fn record(&self) -> R<Option<Rollback>> {
        let p = self.root.join("rollback.json");
        if !exists(&p) {
            return Ok(None);
        }
        let r: Rollback = serde_json::from_str(&read_small(&p, 65536)?).map_err(err)?;
        if !matches!(r.phase.as_str(), "pending" | "ready")
            || !r.backup.starts_with(self.root.join("backups"))
            || r.root
                .as_ref()
                .is_some_and(|p| !p.starts_with(self.root.join("backends")))
        {
            return Err("回滚记录无效，需人工检查".into());
        }
        Ok(Some(r))
    }
    fn write_record(&self, r: Option<&Rollback>) -> R<()> {
        let p = self.root.join("rollback.json");
        if let Some(r) = r {
            atomic_json(&p, r)
        } else {
            if exists(&p) {
                fs::remove_file(p).map_err(err)?
            }
            Ok(())
        }
    }
    fn current_version(&self, portable: &PortableManager) -> String {
        portable
            .backend_version()
            .or_else(|| self.prefs().ok().and_then(|p| p.backend_version))
            .unwrap_or_else(|| self.version.clone())
    }
    fn set_version(&self, v: String) -> R<()> {
        let mut p = self.prefs()?;
        p.backend_version = Some(v);
        atomic_json(&self.root.join("preferences.json"), &p)
    }
    pub fn auto_start(&self) -> bool {
        !self.recovery_pending() && self.prefs().is_ok_and(|p| p.auto_start_portable)
    }
    async fn state(&self, portable: &PortableManager) -> R<Value> {
        let s = portable.portable_status().await;
        Ok(
            json!({"preferences":self.prefs()?,"busy":false,"stopped":portable.idle().await,"ownedRunning":s["owned"].as_bool()==Some(true)&&s["running"].as_bool()==Some(true),"recoveryPending":self.recovery_pending(),"rollbackAvailable":self.record()?.is_some(),"dataRoot":self.data,"backupsRoot":self.root.join("backups"),"backendVersion":self.current_version(portable),"initialized":exists(&self.data.join("wepush-next.db")),"ports":portable.ports().await}),
        )
    }
    async fn choose(app: &AppHandle, title: &'static str) -> R<Option<PathBuf>> {
        let app = app.clone();
        tauri::async_runtime::spawn_blocking(move || native::choose_directory(&app, title))
            .await
            .map_err(err)?
    }
    async fn confirm(app: &AppHandle, detail: &'static str) -> R<bool> {
        let app = app.clone();
        tauri::async_runtime::spawn_blocking(move || {
            native::confirm(&app, "WePush Next 便携数据维护", detail)
        })
        .await
        .map_err(err)
    }
    async fn restore_upgrade(&self, portable: &PortableManager, r: &Rollback, keep: bool) -> R<()> {
        portable.ensure_idle().await?;
        if keep {
            let dir = self.root.join("backups");
            private_dir(&dir)?;
            backup(&self.data, &dir, &self.current_version(portable))?;
        }
        restore(&self.data, &r.backup, &r.prior_version)?;
        portable.set_preferred_root(r.root.clone()).await?;
        self.set_version(r.prior_version.clone())?;
        self.write_record(None)
    }
    async fn upgrade(&self, portable: &PortableManager, source: &Path) -> R<Value> {
        let name = source
            .file_name()
            .and_then(|s| s.to_str())
            .ok_or("无效发行包名称")?;
        let ver = name
            .strip_prefix("wepush-next-")
            .ok_or("选择官方已解压 wepush-next-x.y.z 发行包")?;
        let prior = self.current_version(portable);
        if version(ver)? <= version(&prior)? {
            return Err("升级必须选择更高稳定版本".into());
        }
        let ver = ver.to_owned();
        let source = source.to_owned();
        let old_root = portable.root();
        if old_root.is_none() && exists(&self.data.join("wepush-next.db")) {
            return Err("当前后端目录不可用，不能保留原后端并安全升级".into());
        }
        let me = self.clone();
        let prior2 = prior.clone();
        let ver2 = ver.clone();
        let (candidate, old, snapshot) = tauri::async_runtime::spawn_blocking(move || -> R<_> {
            let managed = me.root.join("backends");
            let candidate = stage_runtime(&source, &managed, &ver2)?;
            let old = old_root
                .as_ref()
                .map(|p| stage_runtime(p, &managed, &prior2))
                .transpose()?;
            let dir = me.root.join("backups");
            private_dir(&dir)?;
            let snap = backup(&me.data, &dir, &prior2)?;
            Ok((candidate, old, snap))
        })
        .await
        .map_err(err)??;
        let record = Rollback {
            phase: "pending".into(),
            root: old,
            backup: snapshot,
            prior_version: prior,
        };
        self.write_record(Some(&record))?;
        let attempt: R<()> = async {
            portable.set_preferred_root(Some(candidate)).await?;
            let r = portable.start(None).await?;
            if r["ok"].as_bool() != Some(true) {
                return Err(r["message"].as_str().unwrap_or("启动失败").to_owned());
            }
            if portable.backend_version().as_deref() != Some(ver.as_str()) {
                return Err("后端实际版本与发行包不一致".into());
            }
            self.set_version(ver)?;
            let ready = Rollback {
                phase: "ready".into(),
                ..record.clone()
            };
            self.write_record(Some(&ready))?;
            Ok(())
        }
        .await;
        match attempt {
            Ok(()) => Ok(result(
                true,
                "新版后端已启动并通过版本与就绪校验，支持回滚",
                pathstr(&record.backup),
            )),
            Err(reason) => {
                let stopped = portable.stop().await;
                if stopped.as_ref().is_err() || !portable.idle().await {
                    return Ok(result(
                        false,
                        format!("新版启动失败，请等待安全停止后回滚：{reason}"),
                        pathstr(&record.backup),
                    ));
                }
                match self.restore_upgrade(portable, &record, false).await {
                    Ok(()) => Ok(result(
                        false,
                        format!("升级失败，已恢复原数据与后端，保持停止：{reason}"),
                        pathstr(&record.backup),
                    )),
                    Err(e) => Ok(result(
                        false,
                        format!("升级失败；备份保留，自动回滚未完成：{e}"),
                        pathstr(&record.backup),
                    )),
                }
            }
        }
    }
    pub async fn dispatch(
        &self,
        app: &AppHandle,
        portable: &PortableManager,
        command: &str,
        args: Value,
    ) -> R<Value> {
        if command == "state" {
            return self.state(portable).await;
        }
        let outcome = self.dispatch_inner(app, portable, command, args).await;
        Ok(outcome.unwrap_or_else(|e| result(false, e, "")))
    }
    async fn dispatch_inner(
        &self,
        app: &AppHandle,
        portable: &PortableManager,
        command: &str,
        args: Value,
    ) -> R<Value> {
        if self.recovery_pending() && !matches!(command, "rollback" | "openBackups" | "openData") {
            return Err("上次升级尚未完成，请先回滚".into());
        }
        if command == "preferences" {
            let patch = if args.is_array() {
                args.get(0).unwrap_or(&Value::Null)
            } else {
                &args
            };
            let map = patch.as_object().ok_or("无效设置")?;
            if map.iter().any(|(k, v)| {
                !matches!(
                    k.as_str(),
                    "firstRunComplete" | "launchAtLogin" | "autoStartPortable"
                ) || !v.is_boolean()
            }) {
                return Err("无效设置".into());
            }
            let mut p = self.prefs()?;
            if let Some(v) = map.get("firstRunComplete").and_then(Value::as_bool) {
                p.first_run_complete = v
            }
            if let Some(v) = map.get("autoStartPortable").and_then(Value::as_bool) {
                p.auto_start_portable = v
            }
            if let Some(v) = map.get("launchAtLogin").and_then(Value::as_bool) {
                let app = app.clone();
                tauri::async_runtime::spawn_blocking(move || native::set_launch_at_login(&app, v))
                    .await
                    .map_err(err)??;
                p.launch_at_login = v
            }
            atomic_json(&self.root.join("preferences.json"), &p)?;
            return Ok(result(true, "启动设置已保存", ""));
        }
        if matches!(command, "openData" | "openBackups") {
            let path = if command == "openData" {
                self.data.clone()
            } else {
                self.root.join("backups")
            };
            private_dir(&path)?;
            let app = app.clone();
            tauri::async_runtime::spawn_blocking(move || native::open_directory(&app, &path))
                .await
                .map_err(err)??;
            return Ok(result(true, "已打开目录", ""));
        }
        let cancelled = || result(false, "已取消操作", "");
        if command == "backup" && !portable.idle().await {
            if !Self::confirm(app, "备份前需安全停止便携后端，完成后保持停止。继续吗？").await?
            {
                return Ok(cancelled());
            }
            let r = portable.stop().await?;
            if r["ok"].as_bool() != Some(true) {
                return Err("后端未安全停止，备份未执行".into());
            }
        }
        portable.ensure_idle().await?;
        if command == "rollback" {
            let r = self.record()?.ok_or("没有可回滚记录")?;
            if !Self::confirm(
                app,
                "将恢复升级前的后端与数据，当前数据另存；不会自动启动。继续吗？",
            )
            .await?
            {
                return Ok(cancelled());
            }
            portable.ensure_idle().await?;
            self.write_record(Some(&Rollback {
                phase: "pending".into(),
                ..r.clone()
            }))?;
            self.restore_upgrade(portable, &r, true).await?;
            return Ok(result(
                true,
                "原后端与升级前数据已恢复，请手动启动",
                pathstr(&r.backup),
            ));
        }
        let(title,detail)=match command {"backup"=>("选择备份保存目录","备份含服务主密钥及数据，请使用私人可信目录。"),"restore"|"importElectron"=>("选择已校验的 WePush Next 便携备份目录（含 Electron 备份）","恢复仅接受离线备份副本，不会读取 Electron 实时配置、API Token 或钥匙串。原备份和当前旧数据保留，恢复后不自动启动。继续？"),"importSystem"=>("选择官方已解压系统备份目录","仅导入离线本地 SQLite 服务数据，不修改原备份或系统服务。请确保原服务已停止，避免重复调度。"),"exportSystem"=>("选择目标平台官方已解压系统备份目录","生成新的系统恢复包，原服务与备份不修改；需管理员手动使用官方 restore 脚本。"),"upgrade"=>("选择官方已解压新版后端发行包","先备份原数据和后端，再尝试启动新版；失败会回滚。请确认原服务不再调度。"),_=>return Err("未知维护操作".into())};
        let Some(source) = Self::choose(app, title).await? else {
            return Ok(cancelled());
        };
        let dest = if command == "exportSystem" {
            let Some(d) = Self::choose(app, "选择系统恢复包保存目录").await? else {
                return Ok(cancelled());
            };
            Some(d)
        } else {
            None
        };
        if !Self::confirm(app, detail).await? {
            return Ok(cancelled());
        }
        portable.ensure_idle().await?;
        if command == "upgrade" {
            return self.upgrade(portable, &source).await;
        }
        let data = self.data.clone();
        let ver = self.current_version(portable);
        let command = command.to_owned();
        tauri::async_runtime::spawn_blocking(move || match command.as_str() {
            "backup" => Ok(result(
                true,
                "备份已校验并保存，请妥善保管",
                pathstr(&backup(&data, &source, &ver)?),
            )),
            "restore" | "importElectron" => Ok(result(
                true,
                "恢复完成，原备份与旧数据保留，请核对任务后手动启动",
                restore(&data, &source, &ver)?
                    .map(|p| pathstr(&p))
                    .unwrap_or_default(),
            )),
            "importSystem" => Ok(result(
                true,
                "系统离线备份已导入，原系统未修改",
                import_system(&data, &source, &ver)?
                    .map(|p| pathstr(&p))
                    .unwrap_or_default(),
            )),
            "exportSystem" => Ok(result(
                true,
                "系统恢复包已生成，使用官方 restore 命令手动恢复",
                pathstr(&export_system(
                    &data,
                    &source,
                    &dest.ok_or("缺少保存目录")?,
                    &ver,
                )?),
            )),
            _ => Err("未知操作".into()),
        })
        .await
        .map_err(err)?
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    fn fixture() -> Stage {
        stage(&std::env::temp_dir(), "wepush-lifecycle-test").unwrap()
    }
    #[test]
    fn backup_restore_tamper_and_source_preserved() {
        let s = fixture();
        let data = s.0.join("data");
        let dest = s.0.join("backups");
        private_dir(&data).unwrap();
        private_dir(&dest).unwrap();
        write_new(&data.join("wepush-next.db"), b"old").unwrap();
        write_new(&data.join("service.log"), b"exclude").unwrap();
        let b = backup(&data, &dest, "1.6.0").unwrap();
        assert!(!b.join("data/service.log").exists());
        fs::write(data.join("wepush-next.db"), b"new").unwrap();
        let old = restore(&data, &b, "1.7.0").unwrap().unwrap();
        assert_eq!(fs::read(data.join("wepush-next.db")).unwrap(), b"old");
        assert_eq!(fs::read(old.join("wepush-next.db")).unwrap(), b"new");
        assert_eq!(fs::read(b.join("data/wepush-next.db")).unwrap(), b"old");
        assert!(restore(&data, &b, "1.5.0").is_err());
        fs::write(b.join("data/wepush-next.db"), b"tampered").unwrap();
        assert!(restore(&data, &b, "1.7.0").is_err());
        assert_eq!(fs::read(data.join("wepush-next.db")).unwrap(), b"old");
    }
    // Interoperability with the actual legacy Electron backup implementation
    // (all files synthetic, no legacy profile or credentials accessed).
    #[test]
    fn electron_export_restores_in_tauri() {
        let s = fixture();
        let legacy = s.0.join("legacy");
        let backups = s.0.join("backups");
        let destination = s.0.join("portable-service");
        private_dir(&legacy).unwrap();
        private_dir(&backups).unwrap();
        write_new(&legacy.join("wepush-next.db"), b"synthetic legacy DB").unwrap();
        write_new(&legacy.join("service.log"), b"not exported").unwrap();
        let output = std::process::Command::new("node")
            .current_dir(env!("CARGO_MANIFEST_DIR"))
            .args(["--input-type=module", "-e", r#"import {createPortableBackup} from '../../desktop/src/main/portable-data.ts'; console.log(await createPortableBackup(process.argv[1],process.argv[2],'1.5.0'));"#])
            .arg(&legacy).arg(&backups).output().unwrap();
        assert!(
            output.status.success(),
            "{}",
            String::from_utf8_lossy(&output.stderr)
        );
        let source = PathBuf::from(String::from_utf8(output.stdout).unwrap().trim());
        restore(&destination, &source, "1.7.0").unwrap();
        assert_eq!(
            fs::read(destination.join("wepush-next.db")).unwrap(),
            b"synthetic legacy DB"
        );
        assert!(!destination.join("service.log").exists());
        assert_eq!(
            fs::read(legacy.join("wepush-next.db")).unwrap(),
            b"synthetic legacy DB"
        );
        assert_eq!(
            fs::read(source.join("data/wepush-next.db")).unwrap(),
            b"synthetic legacy DB"
        );
    }
    #[test]
    fn invalid_relative_paths() {
        for p in [
            "../file", "a/../b", "/abs", "a\\b", "CON.txt", "a/", "a.", "a ", "c:x",
        ] {
            assert!(check_rel(p).is_err(), "{p}");
        }
    }
    #[cfg(unix)]
    #[test]
    fn refuse_symlink_and_hardlink() {
        let s = fixture();
        write_new(&s.0.join("f"), b"x").unwrap();
        std::os::unix::fs::symlink("f", s.0.join("link")).unwrap();
        assert!(inventory(&s.0, false).is_err());
        fs::remove_file(s.0.join("link")).unwrap();
        fs::hard_link(s.0.join("f"), s.0.join("hard")).unwrap();
        assert!(inventory(&s.0, false).is_err());
    }
    #[test]
    fn system_migration_offline_and_config_bounded() {
        let s = fixture();
        let src = s.0.join("system");
        let payload = src.join("payload");
        let service = payload.join("data/service");
        let conf = payload.join(if cfg!(windows) { "data" } else { "config" });
        private_dir(&service.join("secrets")).unwrap();
        private_dir(&conf).unwrap();
        write_new(&service.join("wepush-next.db"), b"synthetic-db").unwrap();
        write_new(
            &service.join("secrets/master-key.json"),
            b"synthetic-not-a-key",
        )
        .unwrap();
        let env="WEPUSH_DATABASE_PATH=/data/service/wepush-next.db\nWEPUSH_MASTER_KEY_PATH=/data/service/secrets/master-key.json\nWEPUSH_ARTIFACT_ROOT=/data/service/artifacts\nWEPUSH_AGENT_CA_KEY_PATH=/data/service/agent-ca/ca-key.pem\nWEPUSH_AGENT_CA_CERTIFICATE_PATH=/data/service/agent-ca/ca-certificate.pem\n";
        write_new(&conf.join("service.env"), env.as_bytes()).unwrap();
        let platform = if cfg!(windows) {
            "windows"
        } else if cfg!(target_os = "macos") {
            "macos"
        } else {
            "linux"
        };
        write_new(
            &src.join("BACKUP-MANIFEST"),
            format!("format=wepush-next-backup-v1\nplatform={platform}\nproductVersion=1.7.0\n")
                .as_bytes(),
        )
        .unwrap();
        let write_sums = || {
            fs::write(
                src.join("SHA256SUMS"),
                inventory(&payload, false)
                    .unwrap()
                    .iter()
                    .map(|e| format!("{}  payload/{}\n", e.sha256, e.path))
                    .collect::<String>(),
            )
            .unwrap()
        };
        write_sums();
        let data = s.0.join("portable");
        assert!(import_system(&data, &src, "1.7.0").unwrap().is_none());
        assert_eq!(
            fs::read(data.join("wepush-next.db")).unwrap(),
            b"synthetic-db"
        );
        let out = s.0.join("output");
        private_dir(&out).unwrap();
        let generated = export_system(&data, &src, &out, "1.7.0").unwrap();
        assert!(generated.is_file());
        assert_eq!(
            fs::read(service.join("wepush-next.db")).unwrap(),
            b"synthetic-db"
        );
        fs::write(
            conf.join("service.env"),
            format!("{env}WEPUSH_DATABASE_KIND=postgresql\n"),
        )
        .unwrap();
        assert!(inspect_system(&src).is_err());
        write_sums();
        assert!(inspect_system(&src).is_err());
    }
    #[test]
    fn refuses_raw_profile_and_nested_backup() {
        let s = fixture();
        let data = s.0.join("portable");
        private_dir(&data).unwrap();
        assert!(backup(&data, &data, "1.7.0").is_err());
        let raw = s.0.join("electron-live-profile");
        private_dir(&raw).unwrap();
        write_new(&raw.join("preferences.json"), b"synthetic").unwrap();
        assert!(restore(&data, &raw, "1.7.0").is_err());
        assert!(!data.join("preferences.json").exists());
    }
}
