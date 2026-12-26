import { app, BrowserWindow, dialog, ipcMain, net, protocol, safeStorage, session, shell } from "electron";
import { execFile } from "node:child_process";
import { randomUUID } from "node:crypto";
import { access, chmod, mkdir, readFile, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import { dirname, join, resolve, sep } from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";
import { promisify } from "node:util";
import { installAiIntegration } from "./ai-integration.js";
import { PortableService } from "./portable-service.js";
import { UpdateManager, startInstaller, type InstallPlan } from "./update-manager.js";

const currentDirectory = dirname(fileURLToPath(import.meta.url));
const developmentUrl = process.env.WEPUSH_UI_URL ?? "http://127.0.0.1:5173";
const productionOrigin = "wepush://app";
const rendererRoot = app.isPackaged
  ? join(process.resourcesPath, "web/dist")
  : resolve(currentDirectory, "../../../web/dist");
const appIcon = app.isPackaged
  ? join(process.resourcesPath, "brand", process.platform === "win32" ? "WePush.ico" : "wepush.png")
  : resolve(currentDirectory, "../../../../../../src/main/resources/icon/logo-512.png");
const executeFile = promisify(execFile);
const serviceName = "WePushNextService";
const serviceLabel = "com.fangxuele.wepush-next.service";
let portable: PortableService;
let updater: UpdateManager;
let pendingInstall: InstallPlan | undefined;
let updateConfirming = false;
let shutdownComplete = false;
let shutdownStarted = false;

interface CommandResult {
  ok: boolean;
  message: string;
  output: string;
}

interface ServiceStatus {
  installed: boolean;
  running: boolean;
  platform: NodeJS.Platform;
  detail: string;
  portable?: Awaited<ReturnType<PortableService["status"]>>;
}

protocol.registerSchemesAsPrivileged([{
  scheme: "wepush",
  privileges: {
    standard: true,
    secure: true,
    supportFetchAPI: true,
    corsEnabled: true,
  },
}]);

async function createWindow(): Promise<void> {
  const window = new BrowserWindow({
    width: 1360,
    height: 860,
    minWidth: 920,
    minHeight: 640,
    title: "WePush Next",
    icon: appIcon,
    backgroundColor: "#f7f7f5",
    show: false,
    titleBarStyle: process.platform === "darwin" ? "hiddenInset" : "default",
    webPreferences: {
      preload: join(currentDirectory, "../preload/index.cjs"),
      nodeIntegration: false,
      contextIsolation: true,
      sandbox: true,
      webSecurity: true,
    },
  });

  window.webContents.setWindowOpenHandler(({ url }) => {
    if (url.startsWith("https://") || url.startsWith("http://127.0.0.1:18990/")) {
      void shell.openExternal(url);
    }
    return { action: "deny" };
  });
  window.webContents.on("will-navigate", (event, url) => {
    let sameOrigin = false;
    try {
      const expected = new URL(app.isPackaged ? productionOrigin : developmentUrl);
      const target = new URL(url);
      sameOrigin = target.protocol === expected.protocol && target.host === expected.host;
    } catch {
      // Malformed navigation targets are denied below.
    }
    if (!sameOrigin) event.preventDefault();
  });
  window.once("ready-to-show", () => window.show());
  if (process.env.WEPUSH_DESKTOP_SMOKE_TEST === "true") {
    window.webContents.on("did-finish-load", () => console.log("Desktop smoke: did-finish-load"));
    window.webContents.on("dom-ready", () => console.log("Desktop smoke: dom-ready"));
    window.webContents.on("did-fail-load", (_event, code, description, url) => console.error("Desktop smoke: load failed", code, description, url));
    window.webContents.on("render-process-gone", (_event, details) => console.error("Desktop smoke: renderer gone", details.reason));
  }

  if (app.isPackaged) {
    await window.loadURL(`${productionOrigin}/index.html`);
  } else {
    await window.loadURL(developmentUrl);
  }
  const updateToken = process.argv.find((argument) => /^--wepush-update-ready=[a-f0-9-]{36}$/.test(argument))?.split("=")[1];
  if (updateToken && app.isPackaged) {
    let rendered = false;
    for (let attempt = 0; attempt < 20 && !rendered; attempt++) {
      rendered = await window.webContents.executeJavaScript("Boolean(document.querySelector('#root')?.textContent?.includes('WePush'))") as boolean;
      if (!rendered) await new Promise((done) => setTimeout(done, 250));
    }
    if (!rendered) throw new Error("Updated desktop renderer failed to initialize");
    const updatesRoot = join(app.getPath("userData"), "updates");
    await mkdir(updatesRoot, { recursive: true, mode: 0o700 });
    await writeFile(join(updatesRoot, "ready-" + updateToken), "ready", { mode: 0o600 });
  }
  if (process.env.WEPUSH_DESKTOP_SMOKE_TEST === "true") {
    const rendered = await window.webContents.executeJavaScript(
      "Boolean(document.querySelector('#root')?.textContent?.includes('WePush'))",
    ) as boolean;
    if (!rendered) throw new Error("Desktop renderer smoke check failed");
    console.log("WePush Next Desktop smoke check passed");
    app.quit();
  }
}

function senderIsTrusted(url: string): boolean {
  try {
    const actual = new URL(url);
    const expected = new URL(app.isPackaged ? productionOrigin : developmentUrl);
    return actual.protocol === expected.protocol && actual.host === expected.host;
  } catch {
    return false;
  }
}

function registerIpcHandlers(): void {
  const trusted = <T extends unknown[], R>(handler: (...args: T) => Promise<R> | R) =>
    async (event: Electron.IpcMainInvokeEvent, ...args: T): Promise<R> => {
      if (!event.senderFrame || !senderIsTrusted(event.senderFrame.url)) throw new Error("Untrusted Desktop IPC caller");
      return handler(...args);
    };

  ipcMain.handle("wepush:update:state", trusted(() => updater.refreshState()));
  ipcMain.handle("wepush:update:preferences", trusted((preferences: unknown) => updater.setPreferences(preferences)));
  ipcMain.handle("wepush:update:check", trusted(() => updater.check()));
  ipcMain.handle("wepush:update:download", trusted(() => updater.download()));
  ipcMain.handle("wepush:update:reveal", trusted(() => {
    const path = updater.archivePath();
    if (path) shell.showItemInFolder(path);
  }));
  ipcMain.handle("wepush:update:install", trusted(async () => {
    if (pendingInstall || updateConfirming || updater.getState().status !== "ready") return updater.getState();
    updateConfirming = true;
    try {
      const response = await dialog.showMessageBox({
        type: "question", title: "安装 WePush Next 更新", buttons: ["稍后", "退出并更新"], defaultId: 0, cancelId: 0,
        message: "安装新版本并重新启动 Desktop？",
        detail: "请先完成正在执行的任务并保存编辑内容。Desktop 启动的便携后端将安全关停。应用目录会备份；用户数据、Token、已安装的系统服务以及远程服务器不会被替换。",
      });
      if (response.response !== 1 || pendingInstall) return updater.getState();
      try {
        pendingInstall = await updater.prepareInstall();
        app.quit();
      } catch (error) {
        updater.installationFailed((error instanceof Error ? error.message : String(error)) +
          (updater.archivePath() ? "；可打开已校验的下载包进行手动更新。" : "；请重新下载。"));
      }
      return updater.getState();
    } finally { updateConfirming = false; }
  }));
  ipcMain.handle("wepush:token:load", trusted(async () => loadToken()));
  ipcMain.handle("wepush:ai:install", trusted(installAiIntegration));
  ipcMain.handle("wepush:token:save", trusted(async (token: string) => saveToken(token)));
  ipcMain.handle("wepush:token:clear", trusted(async () => clearToken()));
  ipcMain.handle("wepush:service:status", trusted(async () => serviceStatus()));
  ipcMain.handle("wepush:service:start", trusted(async () => {
    const status = await localServiceStatus();
    if (!status.installed) return portable.start();
    if ((await portable.status()).owned) return { ok: false, message: "请先停止便携式 Service。", output: "" };
    return controlService("start");
  }));
  ipcMain.handle("wepush:service:stop", trusted(async () => (await portable.status()).owned ? portable.stop() : controlService("stop")));
  ipcMain.handle("wepush:service:portable-start", trusted(async () => {
    if ((await localServiceStatus()).installed) return { ok: false, message: "已安装系统 Service；请使用系统服务，避免两套数据及端口冲突。", output: "" };
    return portable.start();
  }));
  ipcMain.handle("wepush:service:select-portable", trusted(async () => {
    const selection = await dialog.showOpenDialog({ title: "选择已解压的官方 WePush Next 后端发行包", properties: ["openDirectory"] });
    return selection.canceled || !selection.filePaths[0] ? { ok: false, message: "已取消选择", output: "" } : portable.selectRoot(selection.filePaths[0]);
  }));
  ipcMain.handle("wepush:service:logs", trusted(async () => serviceLogs()));
  ipcMain.handle("wepush:service:diagnose", trusted(async () => diagnoseInstallation()));
  ipcMain.handle("wepush:plugin:select-stage", trusted(async () => selectAndStagePlugin()));
  ipcMain.handle("wepush:plugin:activate", trusted(async (name: string) => pluginAction("activate", name)));
  ipcMain.handle("wepush:plugin:rollback", trusted(async (name: string) => pluginAction("rollback", name)));
}

function tokenPath(): string {
  return join(app.getPath("userData"), "api-token.enc");
}

function secureStorageAvailable(): boolean {
  if (!safeStorage.isEncryptionAvailable()) return false;
  return process.platform !== "linux" || safeStorage.getSelectedStorageBackend() !== "basic_text";
}

async function loadToken(): Promise<string> {
  try {
    // A clean profile has no stored credentials. Avoid opening the OS keychain until one actually exists.
    const encrypted = await readFile(tokenPath(), "utf8");
    if (!secureStorageAvailable()) return "";
    return safeStorage.decryptString(Buffer.from(encrypted, "base64"));
  } catch (error) {
    if ((error as NodeJS.ErrnoException).code === "ENOENT") return "";
    throw error;
  }
}

async function saveToken(token: string): Promise<void> {
  const normalized = token.trim();
  if (!normalized) return clearToken();
  if (!secureStorageAvailable()) {
    throw new Error("系统安全存储不可用；为避免明文落盘，Desktop 拒绝保存 API Token");
  }
  await mkdir(dirname(tokenPath()), { recursive: true, mode: 0o700 });
  await writeFile(tokenPath(), safeStorage.encryptString(normalized).toString("base64"), { mode: 0o600 });
  if (process.platform !== "win32") await chmod(tokenPath(), 0o600);
}

async function clearToken(): Promise<void> {
  await rm(tokenPath(), { force: true });
}

async function run(command: string, args: string[], timeout = 30_000): Promise<CommandResult> {
  try {
    const result = await executeFile(command, args, { timeout, maxBuffer: 1024 * 1024 });
    const output = `${result.stdout ?? ""}${result.stderr ?? ""}`.trim();
    return { ok: true, message: output || "操作完成", output };
  } catch (error) {
    const problem = error as Error & { stdout?: string; stderr?: string };
    const output = `${problem.stdout ?? ""}${problem.stderr ?? ""}`.trim();
    return { ok: false, message: output || problem.message, output };
  }
}

async function serviceStatus(): Promise<ServiceStatus> {
  const status = await localServiceStatus();
  const local = await portable.status();
  return { ...status, running: status.running || local.running, portable: local,
    detail: local.owned || !status.installed ? local.detail : status.detail };
}

async function localServiceStatus(): Promise<ServiceStatus> {
  if (process.platform === "win32") {
    const result = await run("powershell.exe", ["-NoProfile", "-NonInteractive", "-Command",
      `$s=Get-Service -Name '${serviceName}' -ErrorAction SilentlyContinue;if($s){$s.Status.ToString()}else{'MISSING'}`]);
    const state = result.output.trim();
    return { installed: state !== "MISSING" && result.ok, running: state === "Running", platform: process.platform, detail: state };
  }
  if (process.platform === "darwin") {
    const result = await run("launchctl", ["print", `system/${serviceLabel}`]);
    const plist = "/Library/LaunchDaemons/com.fangxuele.wepush-next.service.plist";
    return { installed: result.ok || await exists(plist), running: result.ok && /state = running/.test(result.output), platform: process.platform, detail: result.ok ? firstLines(result.output, 12) : result.message };
  }
  const result = await run("systemctl", ["show", "wepush-next-service.service", "--property=LoadState,ActiveState,SubState", "--no-pager"]);
  return { installed: result.ok && /LoadState=loaded/.test(result.output), running: /ActiveState=active/.test(result.output), platform: process.platform, detail: result.output || result.message };
}

async function controlService(action: "start" | "stop"): Promise<CommandResult> {
  if (!(await localServiceStatus()).installed) return { ok: false, message: "系统 Service 未安装；请使用便携式启动或先安装系统服务。", output: "" };
  if (process.platform === "win32") {
    return elevatedPowerShell(`${action === "start" ? "Start" : "Stop"}-Service -Name '${serviceName}' -ErrorAction Stop`);
  }
  if (process.platform === "darwin") {
    const command = action === "start"
      ? `launchctl enable system/${serviceLabel}; launchctl kickstart -k system/${serviceLabel}`
      : `launchctl disable system/${serviceLabel}; launchctl kill TERM system/${serviceLabel}`;
    return run("osascript", ["-e", `do shell script "${appleScriptString(command)}" with administrator privileges`], 60_000);
  }
  const pkexec = await executable("pkexec");
  if (!pkexec) return { ok: false, message: "未找到 pkexec；请在终端用 sudo systemctl 管理 WePush Next Service", output: "" };
  return run(pkexec, ["systemctl", action, "wepush-next-service.service"], 60_000);
}

async function serviceLogs(): Promise<CommandResult> {
  if ((await portable.status()).owned || !(await localServiceStatus()).installed) return tailFiles([portable.logPath]);
  if (process.platform === "win32") {
    const root = join(process.env.ProgramData ?? "C:\\ProgramData", "WePush Next", "logs");
    return run("powershell.exe", ["-NoProfile", "-NonInteractive", "-Command",
      `Get-ChildItem -LiteralPath '${powerShellString(root)}' -Filter 'WePushNextService*' -File -ErrorAction SilentlyContinue|Sort-Object LastWriteTime|Select-Object -Last 3|ForEach-Object {\"=== $($_.Name) ===\";Get-Content -LiteralPath $_.FullName -Tail 120}`]);
  }
  if (process.platform === "darwin") {
    return tailFiles(["/Library/Logs/WePushNext/service.log", "/Library/Logs/WePushNext/service-error.log"]);
  }
  return run("journalctl", ["--unit=wepush-next-service.service", "--lines=200", "--no-pager"]);
}

async function diagnoseInstallation(): Promise<CommandResult> {
  const status = await serviceStatus();
  const root = status.installed ? releaseRoot() : await portable.root() ?? releaseRoot();
  let health = "unreachable";
  try {
    const response = await fetch("http://127.0.0.1:18990/actuator/health/installation", { signal: AbortSignal.timeout(5_000) });
    health = `${response.status} ${await response.text()}`;
  } catch (error) {
    health = error instanceof Error ? error.message : String(error);
  }
  const checks = await Promise.all(["lib/wepush-next-service.jar", "install", "web/index.html"].map(async (relative) => ({
    path: join(root, relative), present: await exists(join(root, relative)),
  })));
  const output = JSON.stringify({ generatedAt: new Date().toISOString(), status, releaseRoot: root, checks, installationHealth: health }, null, 2);
  return { ok: (status.installed || Boolean(status.portable?.available)) && status.running, message: "本机诊断已完成（不含 Token 和 Secret）", output };
}

async function selectAndStagePlugin(): Promise<CommandResult & { name?: string }> {
  const selected = await dialog.showOpenDialog({ properties: ["openFile"], filters: [{ name: "Signed Provider plugin", extensions: ["zip"] }] });
  if (selected.canceled || !selected.filePaths[0]) return { ok: false, message: "已取消选择", output: "" };
  const archive = selected.filePaths[0];
  const result = await runPluginScript("stage", archive);
  const staged = /staged ([A-Za-z0-9._-]+\.zip)/i.exec(result.output)?.[1];
  return { ...result, name: result.ok ? staged : undefined };
}

async function pluginAction(action: "activate" | "rollback", name: string): Promise<CommandResult> {
  const safeName = name.split(/[\\/]/).pop() ?? "";
  if (!safeName.endsWith(".zip") || safeName !== name) return { ok: false, message: "无效的插件文件名", output: "" };
  return runPluginScript(action, safeName);
}

async function runPluginScript(action: "stage" | "activate" | "rollback", value: string): Promise<CommandResult> {
  const root = releaseRoot();
  if (process.platform === "win32") {
    const script = join(root, "plugins", `${action}.ps1`);
    const parameter = action === "stage" ? "Package" : "Name";
    return elevatedPowerShell(`& '${powerShellString(script)}' -${parameter} '${powerShellString(value)}'`);
  }
  const script = join(root, "plugins", `${action}.sh`);
  if (!await exists(script)) return { ok: false, message: `未找到插件工具：${script}`, output: "" };
  if (process.platform === "darwin") {
    const command = `${shellQuote(script)} ${shellQuote(value)}`;
    return run("osascript", ["-e", `do shell script "${appleScriptString(command)}" with administrator privileges`], 120_000);
  }
  const pkexec = await executable("pkexec");
  if (!pkexec) return { ok: false, message: "未找到 pkexec；请在终端用 sudo 执行插件工具", output: "" };
  return run(pkexec, [script, value], 120_000);
}

async function elevatedPowerShell(body: string): Promise<CommandResult> {
  const id = randomUUID();
  const script = join(tmpdir(), `wepush-next-${id}.ps1`);
  const output = join(tmpdir(), `wepush-next-${id}.log`);
  const content = `$ErrorActionPreference='Stop'\ntry { & { ${body} } *>&1 | Out-File -LiteralPath '${powerShellString(output)}' -Encoding utf8; exit 0 } catch { $_ | Out-File -LiteralPath '${powerShellString(output)}' -Encoding utf8; exit 1 }\n`;
  await writeFile(script, content, { mode: 0o600 });
  try {
    const bootstrap = `$p=Start-Process -FilePath 'powershell.exe' -Verb RunAs -ArgumentList @('-NoProfile','-ExecutionPolicy','Bypass','-File','\"${powerShellString(script)}\"') -Wait -PassThru;exit $p.ExitCode`;
    const result = await run("powershell.exe", ["-NoProfile", "-NonInteractive", "-Command", bootstrap], 120_000);
    const captured = await readFile(output, "utf8").catch(() => "");
    return { ok: result.ok, message: captured.trim() || result.message, output: captured.trim() || result.output };
  } finally {
    await rm(script, { force: true });
    await rm(output, { force: true });
  }
}

function releaseRoot(): string {
  if (process.env.WEPUSH_DESKTOP_RELEASE_ROOT) return resolve(process.env.WEPUSH_DESKTOP_RELEASE_ROOT);
  if (process.platform === "win32") return join(process.env.ProgramFiles ?? "C:\\Program Files", "WePush Next", "current");
  return process.platform === "darwin" ? "/Library/WePushNext/current" : "/opt/wepush-next/current";
}

async function tailFiles(paths: string[]): Promise<CommandResult> {
  const sections: string[] = [];
  for (const path of paths) {
    try {
      const lines = (await readFile(path, "utf8")).split(/\r?\n/).slice(-120).join("\n");
      sections.push(`=== ${path} ===\n${lines}`);
    } catch (error) {
      sections.push(`=== ${path} ===\n${error instanceof Error ? error.message : String(error)}`);
    }
  }
  return { ok: sections.some((section) => !section.includes("ENOENT")), message: "已读取最近日志", output: sections.join("\n") };
}

async function executable(name: string): Promise<string | undefined> {
  const result = await run("sh", ["-c", `command -v ${shellQuote(name)}`]);
  return result.ok ? result.output.trim() : undefined;
}

async function exists(path: string): Promise<boolean> {
  try { await access(path); return true; } catch { return false; }
}

function shellQuote(value: string): string { return `'${value.replaceAll("'", "'\\''")}'`; }
function powerShellString(value: string): string { return value.replaceAll("'", "''"); }
function appleScriptString(value: string): string { return value.replaceAll("\\", "\\\\").replaceAll('"', '\\"'); }
function firstLines(value: string, count: number): string { return value.split(/\r?\n/).slice(0, count).join("\n"); }

const instanceLock = app.requestSingleInstanceLock();
if (!instanceLock) app.quit();
app.on("second-instance", () => {
  const window = BrowserWindow.getAllWindows()[0];
  if (window) { if (window.isMinimized()) window.restore(); window.focus(); }
});
app.whenReady().then(async () => {
  if (!instanceLock) return;
  updater = new UpdateManager({ version: app.getVersion(), packaged: app.isPackaged, resources: process.resourcesPath,
    userData: app.getPath("userData"), platform: process.platform, arch: process.arch });
  await updater.initialize();
  portable = new PortableService(app.getPath("userData"), join(process.resourcesPath, "backend"), rendererRoot);
  registerIpcHandlers();
  if (app.isPackaged) {
    protocol.handle("wepush", (request) => {
      const url = new URL(request.url);
      if (url.hostname !== "app") {
        return new Response("Not found", { status: 404 });
      }
      const relativePath = decodeURIComponent(url.pathname).replace(/^\/+/, "") || "index.html";
      const requestedPath = resolve(rendererRoot, relativePath);
      if (process.env.WEPUSH_DESKTOP_SMOKE_TEST === "true") console.log("Desktop smoke: asset", relativePath);
      if (requestedPath !== rendererRoot && !requestedPath.startsWith(rendererRoot + sep)) {
        return new Response("Forbidden", { status: 403 });
      }
      return net.fetch(pathToFileURL(requestedPath).toString());
    });
  }
  session.defaultSession.setPermissionRequestHandler((_webContents, _permission, callback) => callback(false));
  await createWindow();
  app.on("activate", () => {
    if (BrowserWindow.getAllWindows().length === 0) void createWindow();
  });
}).catch((error: unknown) => {
  console.error("Unable to start WePush Next Desktop", error);
  app.exit(1);
});

app.on("before-quit", (event) => {
  if (!portable || shutdownComplete) return;
  event.preventDefault();
  if (updateConfirming && !pendingInstall) return;
  if (shutdownStarted) return;
  shutdownStarted = true;
  void portable.shutdown().then(async (result) => {
    if (!result.ok) {
      shutdownStarted = false;
      if (pendingInstall) {
        await rm(pendingInstall.helperDir, { recursive: true, force: true }).catch(() => undefined);
        pendingInstall = undefined;
        updater.installationFailed(result.message);
      }
      dialog.showErrorBox("WePush Next Service", result.message);
      return;
    }
    if (pendingInstall) {
      try { await startInstaller(pendingInstall); }
      catch (error) {
        await rm(pendingInstall.helperDir, { recursive: true, force: true }).catch(() => undefined);
        pendingInstall = undefined; shutdownStarted = false; portable.cancelShutdown();
        updater.installationFailed(error instanceof Error ? error.message : String(error));
        dialog.showErrorBox("WePush Next 更新", "无法启动更新助手，原程序未替换。");
        return;
      }
    }
    updater?.dispose();
    shutdownComplete = true;
    app.quit();
  });
});

app.on("window-all-closed", () => {
  if (process.platform !== "darwin") app.quit();
});
