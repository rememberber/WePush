import { cp, mkdir, mkdtemp, readFile, readdir, lstat, readlink, realpath, rename, rm, writeFile, access } from "node:fs/promises";
import { basename, dirname, isAbsolute, join, relative, sep } from "node:path";
import { randomUUID } from "node:crypto";
import { PortableService, portableResult, supportsPortableStdin, portableRootProblem } from "./portable-service.ts";
import { createPortableBackup, restorePortableBackup, importSystemBackup, exportSystemMigration } from "./portable-data.ts";

interface Preferences { firstRunComplete: boolean; launchAtLogin: boolean; autoStartPortable: boolean; backendVersion?: string }
interface RollbackRecord { phase: "pending" | "ready"; root?: string; backup: string; priorVersion: string }
type Result = ReturnType<typeof portableResult>;

async function exists(path: string) { try { await access(path); return true; } catch { return false; } }
function descendant(root: string, path: string) {
  const rel = relative(root, path);
  return !rel || (rel !== ".." && !rel.startsWith(".." + sep) && !isAbsolute(rel));
}
function compareVersions(a: string, b: string) {
  const av = a.split(".").map(Number), bv = b.split(".").map(Number);
  for (let i = 0; i < 3; i++) if (av[i] !== bv[i]) return (av[i] ?? 0) - (bv[i] ?? 0);
  return 0;
}
async function atomicJson(path: string, value: unknown) {
  await mkdir(dirname(path), { recursive: true, mode: 0o700 });
  const temporary = path + "." + randomUUID();
  try { await writeFile(temporary, JSON.stringify(value, null, 2) + "\n", { mode: 0o600 }); await rename(temporary, path); }
  finally { await rm(temporary, { force: true }); }
}

export function linuxAutostartEntry(executable: string): string {
  if (!isAbsolute(executable) || /[\r\n\0]/.test(executable)) throw new Error("无效的应用启动路径");
  const escaped = executable.replaceAll("\\", "\\\\").replaceAll('"', '\\"').replaceAll("$", "\\$").replaceAll("`", "\\`").replaceAll("%", "%%");
  return "[Desktop Entry]\n# Managed by WePush Next Desktop\nType=Application\nName=WePush Next\nExec=\"" + escaped +
    "\"\nTerminal=false\nX-GNOME-Autostart-enabled=true\n";
}

export async function setLinuxAutostart(path: string, executable: string, enabled: boolean) {
  if (await exists(path)) {
    const info = await lstat(path);
    if (!info.isFile() || info.isSymbolicLink() || !(await readFile(path, "utf8")).includes("# Managed by WePush Next Desktop"))
      throw new Error("发现同名启动项，不会修改不属于 WePush 的文件");
  }
  if (!enabled) { await rm(path, { force: true }); return; }
  await mkdir(dirname(path), { recursive: true, mode: 0o700 });
  const staged = path + "." + randomUUID();
  try { await writeFile(staged, linuxAutostartEntry(executable), { mode: 0o600 }); await rename(staged, path); }
  finally { await rm(staged, { force: true }); }
}

async function validateRuntimeLinks(root: string) {
  const canonical = await realpath(root);
  async function walk(path: string) {
    for (const item of await readdir(path)) {
      const file = join(path, item), info = await lstat(file);
      if (info.isSymbolicLink()) {
        const target = await readlink(file);
        if (isAbsolute(target) || !descendant(canonical, await realpath(file))) throw new Error("后端 Runtime 含外部链接");
      } else if (info.isDirectory()) await walk(file);
      else if (!info.isFile()) throw new Error("后端 Runtime 含特殊文件");
    }
  }
  await walk(root);
}

export class PortableLifecycle {
  private readonly service: PortableService;
  private readonly version: string;
  private readonly root: string;
  private preferences: Preferences = { firstRunComplete: false, launchAtLogin: false, autoStartPortable: false };
  private rollback?: RollbackRecord;
  private operating = false;

  constructor(service: PortableService, userData: string, version: string) {
    this.service = service; this.version = version; this.root = join(userData, "portable-lifecycle");
  }
  get busy() { return this.operating; }
  get recoveryPending() { return this.rollback?.phase === "pending"; }
  private async currentVersion() { return await this.service.backendVersion() ?? this.preferences.backendVersion ?? this.version; }
  async initialize() {
    await mkdir(this.root, { recursive: true, mode: 0o700 });
    try {
      const value = JSON.parse(await readFile(join(this.root, "preferences.json"), "utf8")) as Preferences;
      this.preferences = { firstRunComplete: value.firstRunComplete === true, launchAtLogin: value.launchAtLogin === true,
        autoStartPortable: value.autoStartPortable === true, ...(typeof value.backendVersion === "string" ? { backendVersion: value.backendVersion } : {}) };
    } catch { /* fresh profile */ }
    try {
      const value = JSON.parse(await readFile(join(this.root, "rollback.json"), "utf8")) as RollbackRecord;
      if (["pending", "ready"].includes(value.phase) && typeof value.backup === "string" && descendant(this.root, value.backup))
        this.rollback = value;
    } catch { /* no transaction */ }
  }
  async state() {
    const status = await this.service.status();
    return { preferences: { ...this.preferences }, busy: this.operating, stopped: this.service.idle(), ownedRunning: status.owned && status.running,
      recoveryPending: this.recoveryPending, rollbackAvailable: !!this.rollback, dataRoot: this.service.dataRoot,
      backupsRoot: join(this.root, "backups"), backendVersion: await this.currentVersion(),
      ports: await this.service.ports(), initialized: await exists(join(this.service.dataRoot, "wepush-next.db")) };
  }

  async setPreferences(patch: Partial<Pick<Preferences, "firstRunComplete" | "launchAtLogin" | "autoStartPortable">>) {
    if (this.operating) throw new Error("正在维护便携式数据");
    const next = { ...this.preferences, ...patch };
    await atomicJson(join(this.root, "preferences.json"), next);
    this.preferences = next;
  }
  private async setVersion(version: string) {
    const next = { ...this.preferences, backendVersion: version };
    await atomicJson(join(this.root, "preferences.json"), next);
    this.preferences = next;
  }
  private async record(value?: RollbackRecord) {
    if (value) await atomicJson(join(this.root, "rollback.json"), value);
    else await rm(join(this.root, "rollback.json"), { force: true });
    this.rollback = value;
  }
  private async exclusive(action: () => Promise<Result>, allowPending = false): Promise<Result> {
    if (this.operating) return portableResult(false, "正在维护便携式数据");
    if (!this.service.idle()) return portableResult(false, "请先停止 Desktop 自己启动的便携式 Service");
    if (this.recoveryPending && !allowPending) return portableResult(false, "上次后端升级尚未结束，请先回滚");
    this.operating = true;
    try { return await action(); }
    catch (error) { return portableResult(false, error instanceof Error ? error.message : String(error)); }
    finally { this.operating = false; }
  }

  backup(destination: string) {
    return this.exclusive(async () => {
      const path = await createPortableBackup(this.service.dataRoot, destination, await this.currentVersion());
      return { ok: true, message: "备份已验证并保存（含敏感数据，请妥善保管）", output: path };
    });
  }
  restore(source: string) {
    return this.exclusive(async () => {
      const prior = await restorePortableBackup(this.service.dataRoot, source, await this.currentVersion());
      return { ok: true, message: "恢复完成，旧数据保留。请核对版本与调度后手动启动。", output: prior ?? "" };
    });
  }
  migrationImport(source: string) {
    return this.exclusive(async () => {
      const prior = await importSystemBackup(this.service.dataRoot, source, await this.currentVersion());
      return { ok: true, message: "已导入离线系统 Service 备份；原系统服务未修改。请勿同时运行两份任务调度。", output: prior ?? "" };
    });
  }
  migrationExport(targetBackup: string, destination: string) {
    return this.exclusive(async () => {
      const archive = await exportSystemMigration(this.service.dataRoot, targetBackup, destination, await this.currentVersion());
      return { ok: true, message: "系统恢复包已生成，须由管理员使用官方 restore 脚本恢复；没有修改已安装系统服务。", output: archive };
    });
  }

  private async stageBackend(source: string, version: string): Promise<string> {
    const managed = join(this.root, "backends");
    await mkdir(managed, { recursive: true, mode: 0o700 });
    const candidate = await mkdtemp(join(managed, "wepush-next-" + version + "-"));
    try {
      await mkdir(join(candidate, "lib"), { mode: 0o700 });
      const jar = join(source, "lib", "wepush-next-service.jar");
      const info = await lstat(jar);
      if (!info.isFile() || info.isSymbolicLink()) throw new Error("后端 JAR 不是普通文件");
      await cp(jar, join(candidate, "lib", "wepush-next-service.jar"));
      if (await supportsPortableStdin(source))
        await cp(join(source, "portable-control-stdin.version"), join(candidate, "portable-control-stdin.version"));
      const runtime = join(source, "runtime");
      if (await exists(runtime)) {
        await validateRuntimeLinks(runtime);
        await cp(runtime, join(candidate, "runtime"), { recursive: true, verbatimSymlinks: true });
        await validateRuntimeLinks(join(candidate, "runtime"));
      }
      return candidate;
    } catch (error) { await rm(candidate, { recursive: true, force: true }); throw error; }
  }

  private async recoverySnapshot() {
    const destination = join(this.root, "backups");
    await mkdir(destination, { recursive: true, mode: 0o700 });
    return createPortableBackup(this.service.dataRoot, destination, await this.currentVersion());
  }
  upgrade(source: string) {
    return this.exclusive(async () => {
      const problem = await portableRootProblem(source);
      if (problem) throw new Error(problem);
      if (!await supportsPortableStdin(source)) throw new Error("请选择支持安全关停的新版后端发行包");
      const candidateVersion = /^wepush-next-(\d+\.\d+\.\d+)$/.exec(basename(source))?.[1];
      if (!candidateVersion) throw new Error("请选择保留官方下载名称 wepush-next-x.y.z 的已解压完整发行包");
      const previousVersion = await this.currentVersion();
      if (compareVersions(candidateVersion, previousVersion) <= 0) throw new Error("升级必须选择更高的稳定版本；降级请使用回滚");
      const runtime = join(source, "runtime");
      await validateRuntimeLinks(runtime);
      if (!await exists(join(runtime, "bin", process.platform === "win32" ? "java.exe" : "java")))
        throw new Error("发行包没有平台对应的 Java runtime");
      const candidate = await this.stageBackend(source, candidateVersion);
      const oldRoot = await this.service.root();
      const snapshot = await this.recoverySnapshot();
      // Preserve original binaries as well as data; app replacement or moved
      // extracted packages won't make a later rollback silently use newer code.
      const recoveryRoot = oldRoot ? await this.stageBackend(oldRoot, previousVersion) : undefined;
      const record: RollbackRecord = { phase: "pending", root: recoveryRoot, backup: snapshot, priorVersion: previousVersion };
      await this.record(record);
      try {
        await this.service.setPreferredRoot(candidate);
        const result = await this.service.start();
        if (!result.ok) throw new Error(result.message);
        const response = await fetch("http://127.0.0.1:18990/api/v1/system/info", { signal: AbortSignal.timeout(5000) });
        const info = response.ok ? await response.json() as { version?: string } : {};
        if (info.version !== candidateVersion) throw new Error("后端实际版本与选择的发行包不一致");
        const health = await fetch("http://127.0.0.1:18990/actuator/health/readiness", { signal: AbortSignal.timeout(5000) });
        if (!health.ok || (await health.json() as { status?: string }).status !== "UP") throw new Error("新版后端未通过就绪检查");
        await this.setVersion(candidateVersion);
        await this.record({ ...record, phase: "ready" });
        return { ok: true, message: "新版后端已启动并通过版本/就绪校验，可在需要时回滚", output: record.backup };
      } catch (error) {
        const reason = error instanceof Error ? error.message : String(error);
        const stopped = await this.service.stop();
        if (!stopped.ok || !this.service.idle())
          return portableResult(false, "新版启动失败，仍在安全关停。升级前数据已保存；停止后点击回滚。" + reason);
        try {
          await this.restoreUpgrade(record, false);
          return { ok: false, message: "升级失败，已恢复原后端与升级前数据（保留停止状态）：" + reason, output: record.backup };
        } catch (rollbackError) {
          return portableResult(false, "升级失败；自动回滚未完成，备份仍保留：" + String(rollbackError));
        }
      }
    });
  }

  private async restoreUpgrade(record: RollbackRecord, keepCurrent: boolean) {
    if (keepCurrent) await this.recoverySnapshot();
    if (record.root && await portableRootProblem(record.root)) throw new Error("原后端目录不可用，不能安全回滚");
    await restorePortableBackup(this.service.dataRoot, record.backup, record.priorVersion);
    await this.service.setPreferredRoot(record.root);
    await this.setVersion(record.priorVersion);
    await this.record(undefined);
  }

  rollbackUpgrade() {
    return this.exclusive(async () => {
      if (!this.rollback) return portableResult(false, "没有可回滚的后端升级记录");
      const record = this.rollback;
      // Persist pending before swapping data; an interrupted rollback blocks startup.
      await this.record({ ...record, phase: "pending" });
      await this.restoreUpgrade(record, true);
      return { ok: true, message: "原后端及升级前数据已恢复，回滚前数据另存。请手动启动。", output: record.backup };
    }, true);
  }
}
