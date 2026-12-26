import { createHash, randomUUID } from "node:crypto";
import { constants, createReadStream, createWriteStream } from "node:fs";
import { pipeline } from "node:stream/promises";
import { access, chmod, copyFile, lstat, mkdir, mkdtemp, open, readFile, readdir, realpath, rename, rm, writeFile } from "node:fs/promises";
import { dirname, isAbsolute, join, relative, sep } from "node:path";
import { execFile } from "node:child_process";
import { promisify } from "node:util";

const portableFormat = "wepush-next-portable-backup-v1";
interface FileDigest { path: string; bytes: number; sha256: string }
interface PortableManifest { format: string; createdAt: string; productVersion: string; files: FileDigest[] }
const checksumPattern = /^[a-f0-9]{64}$/;

async function exists(path: string): Promise<boolean> {
  try { await access(path); return true; } catch { return false; }
}

function safeRelative(path: string): string {
  if (!path || path.includes("\\") || path.includes("\0") || /[\x00-\x1f:]/.test(path) ||
      path.startsWith("/") || isAbsolute(path) || path.split("/").some((part) => !part || part === "." || part === ".." || /[. ]$/.test(part) ||
        /^(CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])(?:\.|$)/i.test(part))) {
    throw new Error("备份含不安全路径");
  }
  return path;
}

function within(root: string, child: string): boolean {
  const path = relative(root, child);
  return !path || (!path.startsWith(".." + sep) && path !== ".." && !isAbsolute(path));
}

async function assertPrivateDirectory(path: string) {
  const info = await lstat(path);
  if (!info.isDirectory() || info.isSymbolicLink()) throw new Error("必须使用普通目录，不能使用链接或特殊文件");
}

async function digest(path: string): Promise<string> {
  const hash = createHash("sha256");
  // No-follow where supported. All paths have also been checked with lstat.
  const flags = constants.O_RDONLY | (process.platform === "win32" ? 0 : constants.O_NOFOLLOW);
  const handle = await open(path, flags);
  for await (const chunk of handle.createReadStream()) hash.update(chunk);
  return hash.digest("hex");
}

async function inventory(root: string, exclude?: (path: string) => boolean): Promise<FileDigest[]> {
  await assertPrivateDirectory(root);
  const out: FileDigest[] = [];
  const seen = new Set<string>();
  async function walk(directory: string, prefix: string) {
    for (const entry of await readdir(directory, { withFileTypes: true })) {
      const path = safeRelative(prefix + entry.name);
      if (exclude?.(path)) continue;
      const key = path.toLocaleLowerCase("en-US");
      if (seen.has(key)) throw new Error("备份中包含重复或大小写冲突路径");
      seen.add(key);
      const absolute = join(root, ...path.split("/"));
      const info = await lstat(absolute);
      if (info.isSymbolicLink()) throw new Error("备份不能包含符号链接");
      if (info.isDirectory()) await walk(absolute, path + "/");
      else if (info.isFile() && info.nlink === 1) out.push({ path, bytes: info.size, sha256: await digest(absolute) });
      else throw new Error("备份不能包含特殊文件或硬链接");
    }
  }
  await walk(root, "");
  return out.sort((a, b) => a.path.localeCompare(b.path));
}

function verifyDigests(actual: FileDigest[], expected: FileDigest[], checkBytes = true) {
  if (actual.length !== expected.length) throw new Error("备份文件集不一致");
  const expectedMap = new Map<string, FileDigest>();
  for (const item of expected) {
    safeRelative(item.path);
    if (!checksumPattern.test(item.sha256) || !Number.isSafeInteger(item.bytes) || item.bytes < 0 || expectedMap.has(item.path))
      throw new Error("无效的备份清单");
    expectedMap.set(item.path, item);
  }
  for (const item of actual) {
    const expectedItem = expectedMap.get(item.path);
    if (!expectedItem || expectedItem.sha256 !== item.sha256 || (checkBytes && expectedItem.bytes !== item.bytes))
      throw new Error("备份文件 SHA-256 校验失败");
  }
}

// Windows ignores POSIX mode bits. Protect the staging directory before copying
// secrets, and set the restored key owner/DACL explicitly so Java's strict
// LocalMasterKeyRing permission verification remains intact. Never change the
// source backup's ACL or weaken the Service's validation.
async function protectWindowsPath(path: string, directory: boolean): Promise<void> {
  if (process.platform !== "win32") return;
  const systemRoot = process.env.SystemRoot || "C:\\Windows";
  const powershell = join(systemRoot, "System32", "WindowsPowerShell", "v1.0", "powershell.exe");
  const script = [
    "$ErrorActionPreference = 'Stop'",
    "$sid = [System.Security.Principal.WindowsIdentity]::GetCurrent().User",
    "$path = $env:WEPUSH_PRIVATE_COPY_PATH",
    // Windows PowerShell launched from PowerShell 7 can inherit its incompatible
    // PSModulePath; the .NET Framework filesystem APIs need no cmdlet modules.
    "$directory = $env:WEPUSH_PRIVATE_COPY_DIRECTORY -eq '1'",
    "$sections = [System.Security.AccessControl.AccessControlSections]'Access,Owner,Group'",
    "$acl = if ($directory) { [System.IO.Directory]::GetAccessControl($path, $sections) } else { [System.IO.File]::GetAccessControl($path, $sections) }",
    // Retain the existing descriptor's group and other metadata. Replace just
    // the DACL with a protected owner-only ACE and set the account as owner.
    "$flags = if ($directory) { 'OICI' } else { '' }",
    "$sddl = 'D:P(A;' + $flags + ';FA;;;' + $sid.Value + ')'",
    "$acl.SetSecurityDescriptorSddlForm($sddl, [System.Security.AccessControl.AccessControlSections]::Access)",
    "$acl.SetOwner($sid)",
    "if ($directory) { [System.IO.Directory]::SetAccessControl($path, $acl) } else { [System.IO.File]::SetAccessControl($path, $acl) }",
    "$actual = if ($directory) { [System.IO.Directory]::GetAccessControl($path, $sections) } else { [System.IO.File]::GetAccessControl($path, $sections) }",
    "if ($actual.GetOwner([System.Security.Principal.SecurityIdentifier]).Value -ne $sid.Value -or -not $actual.AreAccessRulesProtected) { throw 'Private ACL owner/protection verification failed' }",
    "$rules = $actual.GetAccessRules($true, $true, [System.Security.Principal.SecurityIdentifier])",
    "if ($rules.Count -ne 1 -or $rules[0].IdentityReference.Value -ne $sid.Value -or $rules[0].AccessControlType -ne [System.Security.AccessControl.AccessControlType]::Allow -or ($rules[0].FileSystemRights -band [System.Security.AccessControl.FileSystemRights]::FullControl) -ne [System.Security.AccessControl.FileSystemRights]::FullControl) { throw 'Private ACL rule verification failed' }",
    "if ($env:WEPUSH_PRIVATE_COPY_DIRECTORY -eq '1' -and $rules[0].InheritanceFlags -ne [System.Security.AccessControl.InheritanceFlags]'ContainerInherit,ObjectInherit') { throw 'Private ACL inheritance verification failed' }"
  ].join("\n");
  try {
    await promisify(execFile)(powershell, ["-NoProfile", "-NonInteractive", "-EncodedCommand", Buffer.from(script, "utf16le").toString("base64")], {
      env: { ...process.env, WEPUSH_PRIVATE_COPY_PATH: path, WEPUSH_PRIVATE_COPY_DIRECTORY: directory ? "1" : "0" },
      windowsHide: true, timeout: 30_000,
    });
  } catch (error) {
    // Preserve PowerShell's diagnostic for unsupported filesystems or ACL
    // failures, without embedding the command or any secret file contents.
    const failure = error as { stderr?: string; code?: string | number };
    const diagnostic = typeof failure.stderr === "string" ? failure.stderr.trim().slice(0, 1200) : String(failure.code ?? "unknown");
    throw new Error("无法限制备份或恢复数据的 Windows 访问权限，操作已停止: " + diagnostic);
  }
}

async function copyInventory(source: string, destination: string, files: FileDigest[]) {
  await mkdir(destination, { recursive: true, mode: 0o700 });
  for (const file of files) {
    const path = safeRelative(file.path);
    const from = join(source, ...path.split("/"));
    const to = join(destination, ...path.split("/"));
    const info = await lstat(from);
    if (!info.isFile() || info.isSymbolicLink() || info.nlink !== 1) throw new Error("备份来源在复制过程中发生变化");
    await mkdir(dirname(to), { recursive: true, mode: 0o700 });
    if (process.platform === "win32") {
      // Creating the destination as a new file inherits the already restricted
      // stage DACL; Windows CopyFile can instead carry source security attributes.
      await pipeline(createReadStream(from), createWriteStream(to, { flags: "wx", mode: 0o600 }));
      if (/(^|\/)(secrets\/master-key\.json|agent-ca\/ca-key\.pem)$/i.test(path)) await protectWindowsPath(to, false);
    } else {
      await copyFile(from, to, constants.COPYFILE_EXCL);
      await chmod(to, 0o600);
    }
  }
  verifyDigests(await inventory(destination), files);
}

const logFile = (path: string) => /^service\.log(?:\.\d+)?$/.test(path);
function backupName() { return "wepush-next-portable-" + new Date().toISOString().replace(/[:.]/g, "-") + "-" + randomUUID().slice(0, 8); }

// The caller must guarantee its owned Service is stopped for the entire operation.
// Never include Desktop settings, API tokens or system-service data implicitly.
export async function createPortableBackup(dataRoot: string, destination: string, version: string): Promise<string> {
  await mkdir(dataRoot, { recursive: true, mode: 0o700 });
  await assertPrivateDirectory(destination);
  const root = await realpath(dataRoot), target = await realpath(destination);
  if (within(root, target)) throw new Error("备份目录不能位于待备份的数据目录中");
  const stage = await mkdtemp(join(target, ".wepush-portable-backup-"));
  const finalPath = join(target, backupName());
  try {
    await protectWindowsPath(stage, true);
    const files = await inventory(root, logFile);
    await copyInventory(root, join(stage, "data"), files);
    const manifest: PortableManifest = { format: portableFormat, createdAt: new Date().toISOString(),
      productVersion: version, files };
    await writeFile(join(stage, "manifest.json"), JSON.stringify(manifest, null, 2) + "\n", { mode: 0o600 });
    // Verify source is unchanged before exposing the snapshot.
    verifyDigests(await inventory(root, logFile), files);
    await rename(stage, finalPath);
    return finalPath;
  } catch (error) { await rm(stage, { recursive: true, force: true }); throw error; }
}

function assertCompatibleVersion(from: string, to?: string) {
  if (!to) return;
  const parse = (version: string) => /^(?:wepush-next-)?(\d+)\.(\d+)\.(\d+)$/.exec(version)?.slice(1).map(Number);
  const old = parse(from), current = parse(to);
  if (!old || !current) throw new Error("备份版本无法确认，请使用对应版本的官方备份");
  for (let i = 0; i < 3; i++) {
    if (old[i]! > current[i]!) throw new Error("备份版本高于当前后端版本，升级后再恢复");
    if (old[i]! < current[i]!) return;
  }
}
async function checkedPortableBackup(source: string, version?: string): Promise<{ data: string; files: FileDigest[] }> {
  await assertPrivateDirectory(source);
  const manifestInfo = await lstat(join(source, "manifest.json"));
  if (!manifestInfo.isFile() || manifestInfo.isSymbolicLink() || manifestInfo.size > 64 * 1024 * 1024) throw new Error("无效的备份清单");
  const manifest: PortableManifest = JSON.parse(await readFile(join(source, "manifest.json"), "utf8"));
  if (manifest.format !== portableFormat || !Array.isArray(manifest.files)) throw new Error("不支持的便携备份格式");
  assertCompatibleVersion(manifest.productVersion, version);
  const data = join(source, "data");
  verifyDigests(await inventory(data), manifest.files);
  return { data, files: manifest.files };
}

// Atomic same-volume switch. Prior data is always retained; no in-place overwrite.
async function restoreCheckedData(dataRoot: string, input: string, files: FileDigest[]): Promise<string | undefined> {
  const parent = await realpath(dirname(dataRoot));
  const dest = join(parent, relative(dirname(dataRoot), dataRoot));
  if (within(dest, await realpath(input))) throw new Error("备份来源不能位于待恢复的数据目录中");
  const stage = await mkdtemp(join(parent, ".wepush-portable-restore-"));
  const recovery = join(parent, "portable-service.pre-restore-" + randomUUID());
  let moved = false;
  try {
    await protectWindowsPath(stage, true);
    await copyInventory(input, stage, files);
    if (await exists(dest)) { await assertPrivateDirectory(dest); await rename(dest, recovery); moved = true; }
    try { await rename(stage, dest); }
    catch (error) { if (moved) await rename(recovery, dest); throw error; }
    return moved ? recovery : undefined;
  } catch (error) { await rm(stage, { recursive: true, force: true }); throw error; }
}

export async function restorePortableBackup(dataRoot: string, source: string, version?: string): Promise<string | undefined> {
  const { data, files } = await checkedPortableBackup(source, version);
  return restoreCheckedData(dataRoot, data, files);
}

interface SystemBackup { root: string; platform: string; version: string; files: FileDigest[]; serviceFiles: FileDigest[] }
function parseProperties(text: string): Map<string, string> {
  const result = new Map<string, string>();
  for (const line of text.replace(/^\uFEFF/, "").split(/\r?\n/)) {
    if (!line.trim() || line.trimStart().startsWith("#")) continue;
    const match = /^([A-Za-z0-9_]+)=(.*)$/.exec(line.trimStart());
    if (!match || result.has(match[1]!)) throw new Error("系统备份配置格式不受支持");
    result.set(match[1]!, match[2]!.trim());
  }
  return result;
}

function validateStandaloneConfig(env: Map<string, string>) {
  const expected = { WEPUSH_MODE: "standalone", WEPUSH_DATABASE_KIND: "sqlite", WEPUSH_ARTIFACT_KIND: "local",
    WEPUSH_EXECUTION_MODE: "embedded", WEPUSH_BIND_ADDRESS: "127.0.0.1", WEPUSH_SECURITY_ENABLED: "false" };
  for (const [key, value] of Object.entries(expected)) {
    if ((env.get(key) ?? value) !== value) throw new Error("只支持默认本地 SQLite/文件存储 Standalone 系统备份");
  }
  if (env.get("WEPUSH_MASTER_KEY_BASE64") || env.get("WEPUSH_AGENT_GRPC_TLS_ENABLED") === "true")
    throw new Error("外部密钥或 TLS 配置需要人工迁移，不会自动处理");
  const paths = { WEPUSH_DATABASE_PATH: "/service/wepush-next.db", WEPUSH_MASTER_KEY_PATH: "/service/secrets/master-key.json",
    WEPUSH_ARTIFACT_ROOT: "/service/artifacts", WEPUSH_AGENT_CA_KEY_PATH: "/service/agent-ca/ca-key.pem",
    WEPUSH_AGENT_CA_CERTIFICATE_PATH: "/service/agent-ca/ca-certificate.pem" };
  for (const [key, suffix] of Object.entries(paths)) {
    if (!env.get(key)?.replaceAll("\\", "/").endsWith(suffix))
      throw new Error("系统备份使用非默认数据布局，需要人工迁移");
  }
}

async function inspectSystemBackup(root: string): Promise<SystemBackup> {
  await assertPrivateDirectory(root);
  const readSmall = async (name: string, limit: number) => {
    const path = join(root, name), info = await lstat(path);
    if (!info.isFile() || info.isSymbolicLink() || info.size > limit) throw new Error("无效的系统备份清单");
    return readFile(path, "utf8");
  };
  const meta = parseProperties(await readSmall("BACKUP-MANIFEST", 64 * 1024));
  const platform = meta.get("platform");
  if (meta.get("format") !== "wepush-next-backup-v1" || !platform || !["macos", "linux", "windows"].includes(platform))
    throw new Error("请选择官方 backup 脚本生成并解压后的系统备份目录");
  const version = meta.get("productVersion") ?? "unknown";
  const expected = (await readSmall("SHA256SUMS", 128 * 1024 * 1024)).trimEnd().split(/\r?\n/).map((line): FileDigest => {
    const match = /^([a-f0-9]{64})  (payload\/.+)$/.exec(line);
    if (!match) throw new Error("无效的 SHA256SUMS");
    return { path: safeRelative(match[2]!.slice("payload/".length)), sha256: match[1]!, bytes: 0 };
  });
  const files = await inventory(join(root, "payload"));
  verifyDigests(files, expected, false);
  const configPath = platform === "windows" ? "data/service.env" : "config/service.env";
  if (!files.some((file) => file.path === configPath)) throw new Error("缺少系统 service.env 配置");
  validateStandaloneConfig(parseProperties(await readFile(join(root, "payload", ...configPath.split("/")), "utf8")));
  const serviceFiles = files.filter((item) => item.path.startsWith("data/service/"))
    .map((item) => ({ ...item, path: item.path.slice("data/service/".length) }));
  if (!serviceFiles.some((file) => file.path === "wepush-next.db") || !serviceFiles.some((file) => file.path === "secrets/master-key.json"))
    throw new Error("系统备份缺少 SQLite 或配套主密钥");
  if (files.some((file) => file.path.startsWith("data/agent/")))
    throw new Error("包含独立 Agent 数据的系统备份不支持自动迁移");
  return { root, platform, version, files, serviceFiles };
}

// Import only offline, hash-verified Service data. Never execute system backup env files or touch installed services.
export async function importSystemBackup(dataRoot: string, source: string, version?: string): Promise<string | undefined> {
  const system = await inspectSystemBackup(source);
  assertCompatibleVersion(system.version, version);
  return restoreCheckedData(dataRoot, join(system.root, "payload", "data", "service"), system.serviceFiles);
}

// Construct a new official restore archive using a verified target-platform backup
// as the configuration template. The existing target backup and service are untouched.
export async function exportSystemMigration(dataRoot: string, targetBackup: string, destination: string, version: string): Promise<string> {
  const system = await inspectSystemBackup(targetBackup);
  const platform = process.platform === "win32" ? "windows" : process.platform === "darwin" ? "macos" : "linux";
  if (platform !== system.platform) throw new Error("只能为当前平台生成系统恢复包");
  assertCompatibleVersion(version, system.version);
  const portableFiles = await inventory(dataRoot, logFile);
  if (!portableFiles.some((file) => file.path === "wepush-next.db") || !portableFiles.some((file) => file.path === "secrets/master-key.json"))
    throw new Error("便携式数据尚未初始化");
  await assertPrivateDirectory(destination);
  const actual = await realpath(destination);
  if (within(await realpath(dataRoot), actual) || within(await realpath(targetBackup), actual))
    throw new Error("迁移包不能写入原始数据或备份目录");
  const stage = await mkdtemp(join(actual, ".wepush-system-migrate-"));
  const name = "wepush-next-system-migration-" + randomUUID() + (platform === "windows" ? ".zip" : ".tar.gz");
  const pendingArchive = join(stage, name);
  const final = join(actual, name);
  try {
    await protectWindowsPath(stage, true);
    await copyInventory(join(system.root, "payload"), join(stage, "payload"),
      system.files.filter((file) => !file.path.startsWith("data/service/")));
    await copyInventory(dataRoot, join(stage, "payload", "data", "service"), portableFiles);
    const entries = await inventory(join(stage, "payload"));
    const meta = "format=wepush-next-backup-v1\nplatform=" + platform + "\nproductVersion=" + version +
      "\ncreatedAt=" + new Date().toISOString() + "\ncontents=config,database,master-key,artifacts,agent-identity,journal,outbox,plugins\n";
    await writeFile(join(stage, "BACKUP-MANIFEST"), meta, { mode: 0o600 });
    await writeFile(join(stage, "SHA256SUMS"), entries.map((file) => file.sha256 + "  payload/" + file.path).join("\n") + "\n", { mode: 0o600 });
    const args = platform === "windows"
      ? ["-a", "-c", "-f", pendingArchive, "-C", stage, "BACKUP-MANIFEST", "SHA256SUMS", "payload"]
      : ["-czf", pendingArchive, "-C", stage, "BACKUP-MANIFEST", "SHA256SUMS", "payload"];
    await promisify(execFile)(platform === "windows" ? "tar.exe" : "tar", args, { timeout: 300_000, windowsHide: true });
    if (process.platform === "win32") await protectWindowsPath(pendingArchive, false);
    else await chmod(pendingArchive, 0o600);
    await rename(pendingArchive, final);
    return final;
  } finally { await rm(stage, { recursive: true, force: true }); }
}
