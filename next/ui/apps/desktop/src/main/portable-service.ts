import { spawn, execFile, type ChildProcess } from "node:child_process";
import { createConnection } from "node:net";
import { access, mkdir, readFile, writeFile, rename, rm } from "node:fs/promises";
import { join, resolve, sep } from "node:path";
import { pathToFileURL } from "node:url";
import { promisify } from "node:util";
import { setTimeout as delay } from "node:timers/promises";
import { RotatingLog } from "./rotating-log.ts";

export interface PortableStatus {
  available: boolean;
  owned: boolean;
  root?: string;
  running: boolean;
  phase: "starting" | "running" | "stopping" | "stopped";
  detail: string;
}

type Result = { ok: boolean; message: string; output: string };
export const portableResult = (ok: boolean, message: string): Result => ({ ok, message, output: "" });

async function exists(path: string): Promise<boolean> {
  try { await access(path); return true; } catch { return false; }
}

export async function portOccupied(port: number): Promise<boolean> {
  return new Promise((done) => {
    const socket = createConnection({ host: "127.0.0.1", port });
    const finish = (occupied: boolean) => { socket.destroy(); done(occupied); };
    socket.once("connect", () => finish(true));
    socket.once("error", (error: NodeJS.ErrnoException) => finish(error.code !== "ECONNREFUSED"));
    socket.setTimeout(1_000, () => finish(true));
  });
}

export async function supportsPortableStdin(root: string): Promise<boolean> {
  try { return (await readFile(join(root, "portable-control-stdin.version"), "utf8")).trim() === "1"; }
  catch { return false; }
}

export async function portableRootProblem(root: string, platform: NodeJS.Platform = process.platform): Promise<string | undefined> {
  if (!await exists(join(root, "lib", "wepush-next-service.jar"))) {
    return "未找到 lib/wepush-next-service.jar。请选择官方完整后端发行包解压后的目录。";
  }
  if (platform === "win32" && !await supportsPortableStdin(root)) {
    return "此后端发行包过旧，不支持 Windows 安全关停。请下载新版官方完整后端包。";
  }
  return undefined;
}

export function portableEnvironment(dataRoot: string, webRoot?: string, controlStdin = false): NodeJS.ProcessEnv {
  const env = { ...process.env };
  // A desktop-owned standalone instance must not inherit server credentials, config or JVM injection.
  for (const key of Object.keys(env)) {
    if (/^(WEPUSH_|SPRING_|SERVER_|MANAGEMENT_|JAVA_TOOL_OPTIONS$|JDK_JAVA_OPTIONS$|_JAVA_OPTIONS$)/i.test(key)) delete env[key];
  }
  return {
    ...env, WEPUSH_MODE: "standalone", WEPUSH_BIND_ADDRESS: "127.0.0.1", WEPUSH_PORT: "18990",
    WEPUSH_AGENT_GRPC_ADDRESS: "127.0.0.1", WEPUSH_DATABASE_KIND: "sqlite",
    WEPUSH_DATABASE_PATH: join(dataRoot, "wepush-next.db"), WEPUSH_MASTER_KEY_PATH: join(dataRoot, "secrets", "master-key.json"),
    WEPUSH_ARTIFACT_ROOT: join(dataRoot, "artifacts"), WEPUSH_AGENT_CA_KEY_PATH: join(dataRoot, "agent-ca", "ca-key.pem"),
    WEPUSH_AGENT_CA_CERTIFICATE_PATH: join(dataRoot, "agent-ca", "ca-certificate.pem"),
    ...(webRoot ? { WEPUSH_WEB_ROOT: webRoot } : {}),
    ...(controlStdin ? { WEPUSH_PORTABLE_CONTROL_STDIN: "true" } : {}),
  };
}

export class PortableService {
  private child?: ChildProcess;
  private controlStdin = false;
  private stopping?: Promise<Result>;
  private busy = false;
  private quitting = false;
  private lastError = "";
  readonly dataRoot: string;
  readonly logPath: string;
  private readonly selectionPath: string;
  private readonly versionPath: string;

  private readonly userData: string;
  private readonly bundledRoot: string;
  private readonly rendererRoot?: string;

  constructor(userData: string, bundledRoot: string, rendererRoot?: string) {
    this.userData = userData;
    this.bundledRoot = bundledRoot;
    this.rendererRoot = rendererRoot;
    this.dataRoot = join(userData, "portable-service");
    this.logPath = join(this.dataRoot, "service.log");
    this.selectionPath = join(userData, "portable-service-root.json");
    this.versionPath = join(userData, "portable-service-version.json");
  }

  async selectRoot(root: string): Promise<Result> {
    if (this.child || this.busy) return portableResult(false, "请先停止正在运行的便携式 Service。");
    const directory = resolve(root);
    const problem = await portableRootProblem(directory);
    if (problem) return portableResult(false, problem);
    if (await exists(join(this.dataRoot, "wepush-next.db"))) {
      return portableResult(false, "已有数据；请使用后端升级功能先备份并验证新版本。");
    }
    await this.setPreferredRoot(directory);
    this.lastError = "";
    return portableResult(true, "已选择后端发行包，可以启动便携式 Service。");
  }

  private async validRoot(root: string): Promise<boolean> {
    return !await portableRootProblem(root);
  }

  async root(): Promise<string | undefined> {
    try {
      const saved = JSON.parse(await readFile(this.selectionPath, "utf8")) as { root?: string; preferred?: boolean };
      // A manually upgraded DB must not silently fall back to an older bundled JAR.
      if (saved.preferred) return saved.root && await this.validRoot(saved.root) ? saved.root : undefined;
      if (await this.validRoot(this.bundledRoot)) return this.bundledRoot;
      if (saved.root && await this.validRoot(saved.root)) return saved.root;
    } catch (error) {
      if ((error as NodeJS.ErrnoException).code !== "ENOENT") return undefined;
    }
    return await this.validRoot(this.bundledRoot) ? this.bundledRoot : undefined;
  }

  async backendVersion(): Promise<string | undefined> {
    try {
      const value = JSON.parse(await readFile(this.versionPath, "utf8")) as { root?: string; version?: string };
      return value.root === await this.root() && /^\d+\.\d+\.\d+$/.test(value.version ?? "") ? value.version : undefined;
    } catch { return undefined; }
  }

  async preferredRoot(): Promise<string | undefined> {
    try {
      const saved = JSON.parse(await readFile(this.selectionPath, "utf8")) as { root?: string; preferred?: boolean };
      return saved.preferred ? saved.root : undefined;
    } catch { return undefined; }
  }

  async setPreferredRoot(root?: string): Promise<void> {
    if (this.child || this.busy || this.stopping) throw new Error("请先停止便携式 Service");
    if (!root) { await rm(this.selectionPath, { force: true }); return; }
    const problem = await portableRootProblem(root);
    if (problem) throw new Error(problem);
    await mkdir(this.userData, { recursive: true, mode: 0o700 });
    const pending = this.selectionPath + ".new";
    await writeFile(pending, JSON.stringify({ root, preferred: true }), { mode: 0o600 });
    await rename(pending, this.selectionPath);
    this.lastError = "";
  }

  idle(): boolean { return !this.child && !this.busy && !this.stopping && !this.quitting; }
  async ports() {
    return Promise.all([18990, 19090].map(async (port) => ({ port, occupied: await portOccupied(port), owned: Boolean(this.child) })));
  }

  async status(): Promise<PortableStatus> {
    const root = await this.root();
    return { available: Boolean(root), owned: Boolean(this.child), root, running: Boolean(this.child && !this.busy),
      phase: this.stopping ? "stopping" : this.busy ? "starting" : this.child ? "running" : "stopped",
      detail: this.lastError || (root ? "便携式后端已准备好。数据目录：" + this.dataRoot : "请选择新版官方完整后端包，或安装包含后端的 Desktop 发行版。") };
  }

  async start(): Promise<Result> {
    if (this.quitting || this.busy || this.stopping) return portableResult(false, "Service 正在处理另一项操作，请稍后重试。");
    if (this.child) return portableResult(true, "便携式 Service 已启动。");
    this.busy = true;
    try {
      const root = await this.root();
      if (!root) return portableResult(false, "未找到兼容的后端发行包。请先选择新版已解压的官方完整后端目录。");
      if (await portOccupied(18990) || await portOccupied(19090)) return portableResult(false, "18990 或 19090 端口已有服务，请检查端口；不会停止其他进程。");
      const bundledJava = join(root, "runtime", "bin", process.platform === "win32" ? "java.exe" : "java");
      const java = await exists(bundledJava) ? bundledJava : "java";
      const webDirectory = this.rendererRoot && await exists(join(this.rendererRoot, "index.html"))
        ? this.rendererRoot : await exists(join(root, "web", "index.html")) ? join(root, "web") : undefined;
      const controlStdin = await supportsPortableStdin(root);
      const env = portableEnvironment(this.dataRoot, webDirectory ? pathToFileURL(webDirectory + sep).href : undefined, controlStdin);
      const version = await promisify(execFile)(java, ["-version"], { env, timeout: 10_000, windowsHide: true });
      const major = /version\s+"(\d+)/i.exec(version.stderr + version.stdout)?.[1];
      if (!major || Number(major) < 25) return portableResult(false, "需要 Java 25 或更新版本，推荐选择包含 runtime 的官方发行包。");
      if (this.quitting) return portableResult(false, "Desktop 正在退出。");
      await mkdir(this.dataRoot, { recursive: true, mode: 0o700 });
      const log = new RotatingLog(this.logPath, undefined, undefined,
        (error) => { this.lastError = "Service 日志写入失败：" + error.message; });
      await log.initialize();
      {
        let child: ChildProcess;
        try {
          child = spawn(java, ["--enable-native-access=ALL-UNNAMED", "-jar", join(root, "lib", "wepush-next-service.jar")],
            { cwd: this.dataRoot, env, stdio: [controlStdin ? "pipe" : "ignore", "pipe", "pipe"], windowsHide: true });
        } catch (error) { log.end(); throw error; }
        child.stdout?.pipe(log, { end: false });
        child.stderr?.pipe(log, { end: false });
        this.child = child;
        this.controlStdin = controlStdin;
        // A child may exit just before a stop command writes to the pipe.
        // Do not let an EPIPE terminate Desktop itself.
        child.stdin?.on("error", () => {
          if (this.child === child && this.stopping && process.platform !== "win32") child.kill("SIGTERM");
        });
        this.lastError = "";
        child.once("error", (error) => { this.lastError = error.message; });
        child.once("close", (code, signal) => {
          log.end(() => {
            if (this.child === child) { this.child = undefined; this.lastError = "Service 已退出（" + (code ?? signal) + "）。请查看最近日志。"; }
          });
        });
        for (let i = 0; i < 100; i++) {
          if (this.child !== child || this.quitting) break;
          try {
            const response = await fetch("http://127.0.0.1:18990/api/v1/system/info", { signal: AbortSignal.timeout(500) });
            const info = response.ok ? await response.json() as { product?: string; mode?: string; version?: string } : {};
            if (info.product === "WePush Next" && info.mode?.toLowerCase() === "standalone" && this.child === child) {
              if (info.version && /^\d+\.\d+\.\d+$/.test(info.version))
                await writeFile(this.versionPath, JSON.stringify({ root, version: info.version }), { mode: 0o600 }).catch(() => undefined);
              return portableResult(true, "便携式 Service 已就绪，无需管理员权限。");
            }
          } catch { /* Java is still starting. */ }
          await delay(250);
        }
        const error = this.lastError || "Service 未能在等待时间内就绪。请查看最近日志或检查端口。";
        if (this.child === child) {
          const stopResult = await this.stop();
          if (!stopResult.ok) return portableResult(false, error + " " + stopResult.message);
        }
        return portableResult(false, error);
      }
    } catch (error) {
      return portableResult(false, "便携式启动失败：" + (error instanceof Error ? error.message : String(error)));
    } finally { this.busy = false; }
  }

  async stop(): Promise<Result> {
    const child = this.child;
    if (!child) return portableResult(true, "便携式 Service 未运行。");
    if (this.stopping) return this.stopping;
    this.stopping = this.stopChild(child).finally(() => { this.stopping = undefined; });
    return this.stopping;
  }

  private async stopChild(child: ChildProcess): Promise<Result> {
    if (this.controlStdin) {
      const stdin = child.stdin;
      if (stdin && !stdin.destroyed && !stdin.writableEnded) {
        // The child owns the read end and closes Spring on the command or EOF.
        // In particular, never use ChildProcess.kill() on Windows: it is a forced termination.
        stdin.end("shutdown\n");
      } else if (process.platform !== "win32" && !child.kill("SIGTERM")) {
        return portableResult(false, "无法停止便携式 Service，请查看最近日志。");
      }
    } else {
      // Older external packages remain supported on Unix via a graceful JVM SIGTERM.
      if (process.platform === "win32" || !child.kill("SIGTERM")) {
        return portableResult(false, "无法安全停止便携式 Service，请查看最近日志。");
      }
    }
    for (let i = 0; i < 160; i++) {
      if (this.child !== child) { this.lastError = ""; return portableResult(true, "便携式 Service 已停止。"); }
      await delay(250);
    }
    return portableResult(false, "Service 仍在关闭中，不会强制终止正在处理的任务。");
  }

  cancelShutdown(): void { this.quitting = false; }

  async shutdown(): Promise<Result> {
    this.quitting = true;
    while (this.busy && !this.child) await delay(100);
    const result = await this.stop();
    if (!result.ok) this.quitting = false;
    return result;
  }
}
