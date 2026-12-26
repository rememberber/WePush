import { createHash, randomUUID } from "node:crypto";
import { createReadStream, createWriteStream, constants } from "node:fs";
import { access, lstat, mkdir, mkdtemp, readFile, readdir, realpath, rename, rm, stat, writeFile } from "node:fs/promises";
import { basename, dirname, join, resolve, sep } from "node:path";
import { execFile, spawn } from "node:child_process";
import { promisify } from "node:util";
import { Readable, Transform } from "node:stream";
import { pipeline } from "node:stream/promises";

import { RELEASE_METADATA_FILE, RELEASE_SIGNATURE_FILE, RELEASE_SIGNATURE_REQUIRED_FROM, verifyReleaseMetadata } from "./release-trust.ts";

const repository = "rememberber/WePush";
const origin = "https://github.com/" + repository;
const releaseApi = "https://api.github.com/repos/" + repository + "/releases?per_page=100";
const stableVersion = /^(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)$/;
const execute = promisify(execFile);
const interval = 24 * 60 * 60 * 1000;
const maxArchiveBytes = 2 * 1024 ** 3;

export interface UpdatePreferences { autoCheck: boolean; autoDownload: boolean }
export interface UpdateState {
  currentVersion: string; latestVersion?: string; releaseUrl?: string; releaseNotes?: string;
  status: "idle" | "checking" | "current" | "available" | "downloading" | "ready" | "installing" | "error";
  preferences: UpdatePreferences; percent?: number; checkedAt?: string; message?: string;
  supported: boolean; fileName?: string; installResult?: string; preferencesConfigured: boolean;
}
interface Candidate { version: string; tag: string; notes: string; fileName?: string; size?: number; digest?: string; signedMetadata?: boolean; signatureUnavailable?: boolean }
interface ReleaseAsset { name?: unknown; size?: unknown; digest?: unknown }

export function compareVersions(left: string, right: string): number {
  const parse = (version: string) => {
    const [core, suffix] = version.split("-", 2);
    if (!core || !stableVersion.test(core)) throw new Error("无效的版本号");
    return { parts: core.split(".").map(BigInt), prerelease: Boolean(suffix) };
  };
  const a = parse(left), b = parse(right);
  for (let i = 0; i < 3; i++) {
    if (a.parts[i]! !== b.parts[i]!) return a.parts[i]! > b.parts[i]! ? 1 : -1;
  }
  return Number(b.prerelease) - Number(a.prerelease);
}

export function desktopAssetName(version: string, platform: string, arch: string): string | undefined {
  if (!stableVersion.test(version)) return;
  if (platform === "darwin" && arch === "arm64") return `wepush-next-desktop-${version}-macos-arm64.zip`;
  if (platform === "win32" && arch === "x64") return `wepush-next-desktop-${version}-windows-x64.zip`;
  if (platform === "linux" && arch === "x64") return `wepush-next-desktop-${version}-linux-x64.tar.gz`;
  return undefined;
}

export function selectRelease(value: unknown, platform: string, arch: string): Candidate | undefined {
  if (!Array.isArray(value)) throw new Error("发行服务返回了非法数据");
  let best: Candidate | undefined;
  for (const release of value) {
    if (!release || typeof release.tag_name !== "string" || release.draft !== false || release.prerelease !== false) continue;
    const tag = release.tag_name;
    if (!tag.startsWith("next-v")) continue;
    const version = tag.slice(6);
    if (!stableVersion.test(version) || (best && compareVersions(version, best.version) <= 0)) continue;
    const name = desktopAssetName(version, platform, arch);
    const assets: ReleaseAsset[] = Array.isArray(release.assets) ? release.assets : [];
    const matching = assets.filter((asset) => asset && asset.name === name);
    const checksum = assets.filter((asset) => asset && asset.name === "SHA256SUMS");
    const metadataCount = assets.filter((asset) => asset?.name === RELEASE_METADATA_FILE).length;
    const signatureCount = assets.filter((asset) => asset?.name === RELEASE_SIGNATURE_FILE).length;
    const mustSign = compareVersions(version, RELEASE_SIGNATURE_REQUIRED_FROM) >= 0;
    const hasSignedMetadata = metadataCount === 1 && signatureCount === 1;
    const signatureEligible = hasSignedMetadata || (!mustSign && metadataCount === 0 && signatureCount === 0);
    const size = matching[0]?.size;
    const digest = matching[0]?.digest;
    const eligible = !!name && matching.length === 1 && checksum.length === 1 && signatureEligible &&
      typeof size === "number" && Number.isSafeInteger(size) && size > 0 && size <= maxArchiveBytes;
    best = { version, tag, signatureUnavailable: !signatureEligible, notes: typeof release.body === "string" ? release.body.slice(0, 16000) : "",
      ...(eligible ? { fileName: name, size, signedMetadata: hasSignedMetadata, digest: typeof digest === "string" ? digest : undefined } : {}) };
  }
  return best;
}

export function checksumFromManifest(manifest: string, name: string): string {
  const matches = manifest.split(/\r?\n/).map((line) => /^([a-fA-F0-9]{64})\s+\*?([^\s]+)$/.exec(line.trim()))
    .filter((match) => match?.[2] === name);
  if (matches.length !== 1) throw new Error("发行校验清单缺失或包含重复文件名");
  return matches[0]![1]!.toLowerCase();
}

function trustedDownloadUrl(url: URL): boolean {
  return url.protocol === "https:" && !url.username && !url.password && !url.port &&
    ["github.com", "api.github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com"].includes(url.hostname);
}
async function get(url: string, signal: AbortSignal, fetcher: typeof fetch = fetch): Promise<Response> {
  let current = new URL(url);
  for (let redirect = 0; redirect < 6; redirect++) {
    if (!trustedDownloadUrl(current)) throw new Error("发行下载地址不可信");
    const response = await fetcher(current, { redirect: "manual", signal,
      headers: { "User-Agent": "WePush-Next-Desktop", "Accept": "application/vnd.github+json, */*" } });
    if (response.status >= 300 && response.status < 400) {
      const location = response.headers.get("location");
      await response.body?.cancel();
      if (!location) throw new Error("发行下载重定向无效");
      current = new URL(location, current);
      continue;
    }
    if (!response.ok) { await response.body?.cancel(); throw new Error(`发行服务 HTTP ${response.status}`); }
    return response;
  }
  throw new Error("发行下载重定向次数过多");
}

async function boundedBytes(response: Response, maximum: number): Promise<Buffer> {
  if (!response.body) throw new Error("发行响应没有内容");
  const reader = response.body.getReader();
  const chunks: Uint8Array[] = [];
  let size = 0;
  try {
    while (true) {
      const { done, value } = await reader.read();
      if (done) break;
      size += value.length;
      if (size > maximum) throw new Error("发行元数据超出大小限制");
      chunks.push(value);
    }
    return Buffer.concat(chunks);
  } finally { await reader.cancel().catch(() => undefined); reader.releaseLock(); }
}

async function hashFile(path: string): Promise<string> {
  const hash = createHash("sha256");
  for await (const chunk of createReadStream(path)) hash.update(chunk);
  return hash.digest("hex");
}

export async function downloadVerified(response: Response, path: string, size: number, digest: string,
  progress: (percent: number) => void): Promise<void> {
  if (!response.body || !/^[a-f0-9]{64}$/.test(digest) || !Number.isSafeInteger(size) || size <= 0 || size > maxArchiveBytes)
    throw new Error("下载参数无效");
  const partial = path + ".partial";
  let transferred = 0;
  const hash = createHash("sha256");
  try {
    await pipeline(Readable.fromWeb(response.body as import("node:stream/web").ReadableStream),
      new Transform({ transform(chunk: Buffer, _encoding, callback) {
        transferred += chunk.length;
        if (transferred > size) { callback(new Error("下载大小与发行记录不符")); return; }
        hash.update(chunk); progress(Math.min(99, Math.floor(transferred * 100 / size))); callback(null, chunk);
      } }), createWriteStream(partial, { flags: "wx", mode: 0o600 }));
    if (transferred !== size || hash.digest("hex") !== digest) throw new Error("下载完整性校验失败（SHA-256 或文件大小不符）");
    await rename(partial, path);
    progress(100);
  } catch (error) { await rm(partial, { force: true }); throw error; }
}

export interface InstallPlan { command: string; args: string[]; log: string; helperDir: string }
const optionsDefault: UpdatePreferences = { autoCheck: false, autoDownload: false };
export class UpdateManager {
  private state: UpdateState;
  private candidate?: Candidate;
  private archive?: { path: string; digest: string; directory: string };
  private checkPromise?: Promise<UpdateState>;
  private downloadPromise?: Promise<UpdateState>;
  private timer?: ReturnType<typeof setInterval>;
  private lastAttempt = 0;
  private readonly root: string;
  private readonly preferenceFile: string;
  private readonly resultFile: string;
  private readonly config: { version: string; packaged: boolean; resources: string; userData: string; platform: string; arch: string };

  constructor(config: { version: string; packaged: boolean; resources: string; userData: string; platform: string; arch: string }) {
    this.config = config;
    this.root = join(config.userData, "updates");
    this.preferenceFile = join(this.root, "preferences.json");
    this.resultFile = join(this.root, "last-install.txt");
    this.state = { currentVersion: config.version, status: "idle", preferences: { ...optionsDefault },
      supported: config.packaged && !!desktopAssetName("1.0.0", config.platform, config.arch), preferencesConfigured: false };
  }
  getState(): UpdateState { return { ...this.state, preferences: { ...this.state.preferences } }; }
  async refreshState(): Promise<UpdateState> {
    try { this.state.installResult = (await readFile(this.resultFile, "utf8")).slice(0, 1000); } catch { /* no result */ }
    return this.getState();
  }
  async initialize(): Promise<void> {
    try {
      const data = JSON.parse(await readFile(this.preferenceFile, "utf8"));
      this.state.preferences = { autoCheck: data.autoCheck === true, autoDownload: data.autoDownload === true && data.autoCheck === true };
      this.state.preferencesConfigured = typeof data.autoCheck === "boolean";
    } catch { /* first launch and malformed settings are both opt-out */ }
    try { this.state.installResult = (await readFile(this.resultFile, "utf8")).slice(0, 1000); } catch { /* no prior update */ }
    if (!this.config.packaged) return;
    // Only reap the updater's own abandoned temporary files; preserve a verified pending archive.
    try {
      for (const entry of await readdir(this.root, { withFileTypes: true })) {
        if (!entry.isDirectory()) continue;
        const path = join(this.root, entry.name);
        const pending = /^pending-(\d+\.\d+\.\d+)$/.exec(entry.name);
        if (pending && stableVersion.test(pending[1]!) && compareVersions(pending[1]!, this.config.version) <= 0)
          await rm(path, { recursive: true, force: true });
        else if (/^download-[A-Za-z0-9]+$/.test(entry.name) && Date.now() - (await stat(path)).mtimeMs > 7 * interval)
          await rm(path, { recursive: true, force: true });
      }
    } catch { /* no cache to clean */ }
    this.timer = setInterval(() => this.backgroundCheck(), 60_000);
    this.timer.unref();
    this.backgroundCheck();
  }
  dispose(): void { if (this.timer) clearInterval(this.timer); }
  async setPreferences(value: unknown): Promise<UpdateState> {
    const input = value as Partial<UpdatePreferences> | null;
    if (!input || typeof input.autoCheck !== "boolean" || typeof input.autoDownload !== "boolean") throw new Error("无效的更新设置");
    const preferences = { autoCheck: input.autoCheck, autoDownload: input.autoCheck && input.autoDownload };
    await mkdir(this.root, { recursive: true, mode: 0o700 });
    const temporary = this.preferenceFile + "." + randomUUID();
    try { await writeFile(temporary, JSON.stringify(preferences), { mode: 0o600, flag: "wx" }); await rename(temporary, this.preferenceFile); }
    finally { await rm(temporary, { force: true }); }
    this.state.preferences = preferences;
    this.state.preferencesConfigured = true;
    this.backgroundCheck();
    if (preferences.autoDownload && this.state.status === "available" && this.candidate?.fileName) void this.download();
    return this.getState();
  }
  private backgroundCheck(): void {
    if (this.state.preferences.autoCheck && Date.now() - this.lastAttempt >= interval && this.config.packaged)
      void this.check();
  }
  check(): Promise<UpdateState> {
    if (this.checkPromise) return this.checkPromise;
    if (["downloading", "installing"].includes(this.state.status)) return Promise.resolve(this.getState());
    this.lastAttempt = Date.now();
    this.checkPromise = this.performCheck().finally(() => { this.checkPromise = undefined; });
    return this.checkPromise;
  }
  private async performCheck(): Promise<UpdateState> {
    const wasReady = this.state.status === "ready";
    this.state.status = "checking"; this.state.message = undefined;
    try {
      const response = await get(releaseApi, AbortSignal.timeout(15_000));
      const candidate = selectRelease(await response.json(), this.config.platform, this.config.arch);
      if (!candidate) throw new Error("未找到稳定版 WePush Next");
      this.state.checkedAt = new Date().toISOString();
      if (wasReady && candidate.version === this.candidate?.version && this.archive) {
        this.state.status = "ready"; return this.getState();
      }
      if (this.archive) { await rm(this.archive.directory, { recursive: true, force: true }); this.archive = undefined; }
      this.candidate = candidate;
      this.state.latestVersion = candidate.version;
      this.state.releaseUrl = origin + "/releases/tag/" + candidate.tag;
      this.state.releaseNotes = candidate.notes;
      this.state.fileName = candidate.fileName;
      this.state.percent = undefined;
      this.state.status = compareVersions(candidate.version, this.config.version) > 0 ? "available" : "current";
      if (this.state.status === "available" && (!candidate.fileName || !this.state.supported))
        this.state.message = candidate.signatureUnavailable
          ? "发行签名缺失或不完整，已禁止自动下载和安装。请联系维护者核验发行。"
          : "当前平台或开发环境不支持自动安装，请查看发行页。";
      else if (this.state.status === "available" && !candidate.signedMetadata)
        this.state.message = "旧版发行仅有 SHA-256 校验，尚无独立发行签名；建议升级到已签名的版本。";
      if (this.state.status === "available" && this.state.supported && candidate.fileName && this.state.preferences.autoDownload)
        queueMicrotask(() => void this.download());
    } catch (error) { this.state.status = wasReady ? "ready" : "error"; this.state.message = problem(error); }
    return this.getState();
  }
  download(): Promise<UpdateState> {
    if (this.downloadPromise) return this.downloadPromise;
    if (this.state.status === "ready" || this.state.status === "installing" || this.state.status === "checking")
      return Promise.resolve(this.getState());
    this.downloadPromise = this.performDownload().finally(() => { this.downloadPromise = undefined; });
    return this.downloadPromise;
  }
  private async performDownload(): Promise<UpdateState> {
    const candidate = this.candidate;
    if (!this.state.supported || !candidate?.fileName || !candidate.size || compareVersions(candidate.version, this.config.version) <= 0)
      return this.getState();
    this.state.status = "downloading"; this.state.percent = 0; this.state.message = undefined;
    let directory: string | undefined;
    try {
      const base = origin + "/releases/download/" + candidate.tag + "/";
      const manifest = await get(base + "SHA256SUMS", AbortSignal.timeout(15_000));
      const checksums = await boundedBytes(manifest, 256 * 1024);
      if (candidate.signedMetadata || compareVersions(candidate.version, RELEASE_SIGNATURE_REQUIRED_FROM) >= 0) {
        const metadata = await boundedBytes(await get(base + RELEASE_METADATA_FILE, AbortSignal.timeout(15_000)), 8192);
        const signature = await boundedBytes(await get(base + RELEASE_SIGNATURE_FILE, AbortSignal.timeout(15_000)), 64);
        verifyReleaseMetadata(metadata, signature, checksums, candidate.tag);
      }
      const digest = checksumFromManifest(checksums.toString("utf8"), candidate.fileName);
      if (candidate.digest && candidate.digest !== "sha256:" + digest) throw new Error("GitHub 文件摘要与发行校验清单不一致");
      await mkdir(this.root, { recursive: true, mode: 0o700 });
      directory = join(this.root, "pending-" + candidate.version);
      const path = join(directory, candidate.fileName);
      let reusable = false;
      try {
        reusable = !(await lstat(directory)).isSymbolicLink() && !(await lstat(path)).isSymbolicLink() &&
          (await stat(path)).size === candidate.size && await hashFile(path) === digest;
      } catch { /* no cached archive */ }
      if (!reusable) {
        await rm(directory, { recursive: true, force: true });
        await mkdir(directory, { mode: 0o700 });
        const response = await get(base + candidate.fileName, AbortSignal.timeout(20 * 60_000));
        await downloadVerified(response, path, candidate.size, digest, (percent) => { this.state.percent = percent; });
      }
      this.state.percent = 100;
      this.archive = { path, digest, directory }; this.state.status = "ready";
      // Do not accumulate hundreds of MB for each superseded, never-installed release.
      try {
        for (const entry of await readdir(this.root, { withFileTypes: true })) {
          if (entry.isDirectory() && /^pending-\d+\.\d+\.\d+$/.test(entry.name) && join(this.root, entry.name) !== directory)
            await rm(join(this.root, entry.name), { recursive: true, force: true });
        }
      } catch { /* cache cleanup must not invalidate a verified download */ }
    } catch (error) {
      if (directory) await rm(directory, { recursive: true, force: true }).catch(() => undefined);
      this.state.status = "error"; this.state.message = problem(error);
    }
    return this.getState();
  }
  archivePath(): string | undefined { return this.archive?.path; }
  async prepareInstall(): Promise<InstallPlan> {
    const candidate = this.candidate, archive = this.archive;
    if (this.state.status !== "ready" || !candidate?.fileName || !archive || !this.state.supported) throw new Error("更新包尚未就绪");
    this.state.status = "installing";
    try {
      if (await hashFile(archive.path).catch(() => "") !== archive.digest) {
        await rm(archive.directory, { recursive: true, force: true }).catch(() => undefined);
        this.archive = undefined;
        throw new Error("更新包重新校验失败，请重新下载");
      }
      const plan = await prepareReplacement(this.config, candidate, archive.path, this.resultFile);
      this.state.message = "正在准备退出并安装更新";
      return plan;
    } catch (error) { this.state.status = this.archive ? "ready" : "error"; this.state.message = problem(error); throw error; }
  }
  installationFailed(message: string): void { this.state.status = this.archive ? "ready" : "error"; this.state.message = message; }
}

function problem(error: unknown): string { return (error instanceof Error ? error.message : String(error)).slice(0, 500); }

function samePath(left: string, right: string, windows: boolean): boolean {
  return windows ? left.toLowerCase() === right.toLowerCase() : left === right;
}

export async function prepareReplacement(config: { resources: string; userData: string; platform: string; version: string },
  candidate: Candidate, archive: string, resultFile: string): Promise<InstallPlan> {
  if (!candidate.fileName || compareVersions(candidate.version, config.version) <= 0) throw new Error("不允许降级或同版本覆盖");
  const mac = config.platform === "darwin", windows = config.platform === "win32";
  const system32 = join(process.env.SystemRoot ?? "C:\\Windows", "System32");
  const target = resolve(config.resources, mac ? "../.." : "..");
  const parent = dirname(target);
  const metadataPath = (root: string) => join(root, mac ? "Contents/Resources/app/package.json" : "resources/app/package.json");
  const exeRelative = mac ? "Contents/MacOS/WePush Next" : windows ? "WePush Next.exe" : "wepush-next";
  // Never replace arbitrary folders or an app whose user data is inside the installation.
  const existing = JSON.parse(await readFile(metadataPath(target), "utf8"));
  const profile = await realpath(config.userData);
  if (existing.name !== "wepush-next-desktop" || existing.version !== config.version ||
      (await lstat(target)).isSymbolicLink() || !samePath(await realpath(target), target, windows) ||
      (mac && (!target.endsWith(".app") || target.includes("/AppTranslocation/"))) ||
      (!mac && !samePath(basename(target), "WePush Next", windows)) ||
      samePath(profile, target, windows) || (windows ? profile.toLowerCase().startsWith(target.toLowerCase() + sep) : profile.startsWith(target + sep))) throw new Error("当前安装位置不适合自动替换，请手动安装已校验的发行包。");
  await access(parent, constants.W_OK);
  const helperDir = await mkdtemp(join(parent, ".wepush-next-update-"));
  const extracted = join(helperDir, "extracted");
  try {
    await mkdir(extracted);
    if (mac) await execute("/usr/bin/ditto", ["-x", "-k", archive, extracted], { timeout: 180_000 });
    else if (windows) await execute(join(system32, "tar.exe"), ["-xf", archive, "-C", extracted], { timeout: 180_000, windowsHide: true });
    else await execute("/usr/bin/tar", ["-xzf", archive, "-C", extracted], { timeout: 180_000 });
    const folder = candidate.fileName.replace(/\.(zip|tar\.gz)$/, "");
    const source = join(extracted, folder, mac ? "WePush Next.app" : "WePush Next");
    const staged = join(helperDir, "next");
    if (!samePath(await realpath(source), source, windows) || (await lstat(source)).isSymbolicLink()) throw new Error("发行包目录布局无效");
    const metadata = JSON.parse(await readFile(metadataPath(source), "utf8"));
    if (metadata.name !== "wepush-next-desktop" || metadata.version !== candidate.version) throw new Error("发行包中的版本或产品不匹配");
    const resources = join(source, mac ? "Contents/Resources" : "resources");
    for (const entry of ["app/dist/main/index.js", "web/dist/index.html", "backend/lib/wepush-next-service.jar",
      "backend/runtime/bin/" + (windows ? "java.exe" : "java")]) await access(join(resources, entry));
    await access(join(source, exeRelative), constants.X_OK);
    if (mac) await execute("/usr/bin/codesign", ["--verify", "--deep", "--strict", source], { timeout: 60_000 });
    // Stage on the same filesystem; the two rename operations can be rolled back without copying.
    await rename(source, staged);
    await rm(extracted, { recursive: true, force: true });
    const token = randomUUID();
    const ready = join(config.userData, "updates", "ready-" + token);
    const log = join(config.userData, "updates", "install-" + token + ".log");
    const backup = join(helperDir, "previous");
    const script = join(helperDir, windows ? "install.ps1" : "install.sh");
    await writeFile(script, windows ? "\uFEFF" + windowsInstaller : unixInstaller, { mode: 0o700, flag: "wx" });
    const params = [String(process.pid), target, staged, backup, exeRelative, config.userData, token, ready, resultFile, log, candidate.version];
    return windows ? { command: join(system32, "WindowsPowerShell/v1.0/powershell.exe"), args: ["-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-File", script, ...params], log, helperDir }
      : { command: "/bin/sh", args: [script, ...params], log, helperDir };
  } catch (error) { await rm(helperDir, { recursive: true, force: true }).catch(() => undefined); throw error; }
}

export async function startInstaller(plan: InstallPlan): Promise<void> {
  const child = spawn(plan.command, plan.args, { detached: true, stdio: "ignore", windowsHide: true, cwd: plan.helperDir });
  await new Promise<void>((resolve, reject) => { child.once("spawn", resolve); child.once("error", reject); });
  child.unref();
}

// Arguments are literal paths passed by the trusted main process. No shell interpolation of release metadata.
export const unixInstaller = `#!/bin/sh
set -eu
pid=$1; target=$2; staged=$3; backup=$4; exe=$5; profile=$6; token=$7; ready=$8; result=$9
shift 9
log=$1; version=$2
exec >>"$log" 2>&1
report() { printf '%s\\n' "$1" >"$result"; }
i=0
while kill -0 "$pid" 2>/dev/null; do
  i=$((i+1)); [ "$i" -lt 120 ] || { report "更新已取消：旧 Desktop 未退出。"; exit 1; }
  sleep 1
done
if ! mv "$target" "$backup"; then
  report "更新失败：无法备份旧程序，原安装未改动。"
  nohup "$target/$exe" "--user-data-dir=$profile" >>"$log" 2>&1 &
  exit 1
fi
if ! mv "$staged" "$target"; then
  mv "$backup" "$target" || { report "恢复失败，请从 $backup 恢复原程序。"; exit 1; }
  report "安装失败，已恢复旧程序。"
  nohup "$target/$exe" "--user-data-dir=$profile" >>"$log" 2>&1 &
  exit 1
fi
nohup "$target/$exe" "--user-data-dir=$profile" "--wepush-update-ready=$token" >>"$log" 2>&1 &
newpid=$!
i=0
while [ ! -f "$ready" ] && kill -0 "$newpid" 2>/dev/null && [ "$i" -lt 60 ]; do i=$((i+1)); sleep 1; done
if [ -f "$ready" ]; then
  rm -f "$ready"
  report "已升级到 \${version}；旧程序备份保留在 $backup"
elif kill -0 "$newpid" 2>/dev/null; then
  report "新版仍在运行但启动确认超时；旧程序备份保留在 $backup"
else
  mv "$target" "$staged" && mv "$backup" "$target" || { report "新版启动失败，请从 $backup 恢复。"; exit 1; }
  report "新版启动失败，已恢复旧程序。"
  nohup "$target/$exe" "--user-data-dir=$profile" >>"$log" 2>&1 &
fi
`;

export const windowsInstaller = `param([int]$OldPid,[string]$Target,[string]$Staged,[string]$Backup,[string]$Exe,[string]$UserData,[string]$Token,[string]$Ready,[string]$Result,[string]$Log,[string]$Version)
$ErrorActionPreference = 'Stop'
function Report([string]$Message) { [IO.File]::WriteAllText($Result,$Message,[Text.UTF8Encoding]::new($false)) }
function Launch([string]$Argument) {
  $argv = @('"' + '--user-data-dir=' + $UserData + '"')
  if ($Argument) { $argv += $Argument }
  Start-Process -FilePath (Join-Path $Target $Exe) -ArgumentList $argv -WorkingDirectory $Target -PassThru
}
try {
  $old = Get-Process -Id $OldPid -ErrorAction SilentlyContinue
  if ($old -and -not $old.WaitForExit(120000)) { Report '更新已取消：旧 Desktop 未退出。'; exit 1 }
  $moved = $false
  for ($i=0;$i -lt 30;$i++) {
    try { Move-Item -LiteralPath $Target -Destination $Backup; $moved=$true; break } catch { Start-Sleep -Seconds 1 }
  }
  if (-not $moved) { Report '更新失败：无法备份旧程序，原安装未改动。'; Launch '' | Out-Null; exit 1 }
  try { Move-Item -LiteralPath $Staged -Destination $Target } catch {
    Move-Item -LiteralPath $Backup -Destination $Target
    Report '安装失败，已恢复旧程序。'; Launch '' | Out-Null; exit 1
  }
  $p = $null
  try { $p = Launch ('--wepush-update-ready=' + $Token) } catch { $_ | Out-File -LiteralPath $Log -Append }
  for ($i=0;$i -lt 60 -and $p -and -not $p.HasExited -and -not (Test-Path -LiteralPath $Ready);$i++) { Start-Sleep -Seconds 1 }
  if (Test-Path -LiteralPath $Ready) {
    Remove-Item -LiteralPath $Ready -Force
    Report "已升级到 $($Version)；旧程序备份保留在 $Backup"
  } elseif ($p -and -not $p.HasExited) {
    Report "新版仍在运行但启动确认超时；旧程序备份保留在 $Backup"
  } else {
    Move-Item -LiteralPath $Target -Destination $Staged
    Move-Item -LiteralPath $Backup -Destination $Target
    Report '新版启动失败，已恢复旧程序。'; Launch '' | Out-Null
  }
} catch {
  $_ | Out-File -LiteralPath $Log -Append
  Report "更新失败，请检查日志 $Log 和备份 $Backup"
  exit 1
}
`;
