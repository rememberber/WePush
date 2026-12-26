// Exercises the packaged Electron app, its real IPC bridge, and its bundled local backend.
import { _electron, expect as baseExpect } from "@playwright/test";
import assert from "node:assert/strict";
import { cp, mkdir, mkdtemp, readFile, readdir, realpath, rm, writeFile, access } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join, resolve } from "node:path";
import { createConnection } from "node:net";
import { checkNativePushWizard } from "./wizard-native-check.mjs";

const expect = baseExpect.configure({ timeout: 15_000 });

const executablePath = process.argv[2];
if (!executablePath) throw new Error("Pass a packaged Desktop executable with a bundled backend");
// Fail closed: never connect to or stop a developer's real Service or Agent.
const servicePorts = [18990, 19090];
function portOccupied(port) {
  return new Promise((done) => {
    const socket = createConnection({ host: "127.0.0.1", port });
    const finish = (occupied) => { socket.destroy(); done(occupied); };
    socket.once("connect", () => finish(true));
    socket.once("error", (error) => finish(error.code !== "ECONNREFUSED"));
    socket.setTimeout(1000, () => finish(true));
  });
}
async function portsFree() {
  return !(await Promise.all(servicePorts.map(portOccupied))).some(Boolean);
}
assert.ok(await portsFree(), "Ports 18990 and 19090 must be unused for this isolated test");

const profile = await mkdtemp(join(tmpdir(), "wepush-desktop-e2e-"));
const downloads = join(profile, "qa-downloads");
await mkdir(downloads);
const environment = { ...process.env };
// CI may run the short renderer-only smoke first; that mode exits on page load.
delete environment.WEPUSH_DESKTOP_SMOKE_TEST;
let desktop;
let page;
let disposableProfileConfirmed = false;
let success = false;
const nav = (name) => page.getByRole("navigation", { name: "主导航" })
  .getByRole("button", { name: name === "运行中心" ? /^运行中心(?: \d+)?$/ : name, exact: true });
const status = () => page.evaluate(() => window.wepushDesktop.service.status());

let expectedBackendRoot;
async function launchDesktop() {
  assert.ok(await portsFree(), "Refusing to restart with occupied backend ports");
  desktop = await _electron.launch({
    executablePath: resolve(executablePath), env: environment,
    args: ["--user-data-dir=" + profile, ...(process.platform === "linux" && process.env.CI ? ["--no-sandbox"] : [])],
    timeout: 60_000,
  });
  const actual = await desktop.evaluate(({ app }) => ({
    userData: app.getPath("userData"), packaged: app.isPackaged, resources: process.resourcesPath,
  }));
  assert.equal(await realpath(actual.userData), await realpath(profile), "Refusing to test outside the disposable user-data directory");
  disposableProfileConfirmed = true;
  assert.equal(actual.packaged, true, "This smoke test must exercise the packaged native app");
  page = await desktop.firstWindow({ timeout: 60_000 });
  page.on("pageerror", (error) => console.error("Renderer error:", error));
  await page.waitForLoadState("domcontentloaded");
  await expect.poll(() => page.evaluate(() => Boolean(window.wepushDesktop?.service?.status)), { timeout: 30_000 }).toBe(true);
  const initial = await status();
  assert.ok(!initial.installed, "Refusing to test when a system Service is installed");
  assert.ok(initial.portable?.available && !initial.portable?.owned, "Bundled Service should be available but not running at launch");
  assert.equal(await realpath(initial.portable.root), await realpath(expectedBackendRoot ?? join(actual.resources, "backend")),
    "Refusing to test an external backend rather than the packaged backend");
  await expect(page.getByText("Service 未连接", { exact: true })).toBeVisible({ timeout: 30_000 });
  if (process.platform === "darwin") {
    const windowState = await desktop.evaluate(({ BrowserWindow }) => {
      const window = BrowserWindow.getAllWindows()[0];
      return { movable: window.isMovable(), resizable: window.isResizable(), bounds: window.getBounds() };
    });
    assert.ok(windowState.movable && windowState.resizable);
    const verifyRegions = async () => {
      const regions = await page.evaluate(() => {
        const property = (selector) => getComputedStyle(document.querySelector(selector)).getPropertyValue("app-region");
        return { topbar: property(".topbar"), brand: property(".brand-row"), safe: property(".sidebar-window-drag"),
          back: property(".history-controls button"), search: property(".command-button"),
          theme: property(".theme-toggle"), status: property(".connection-pill"), sidebar: property(".sidebar"),
          safeWidth: document.querySelector(".sidebar-window-drag").getBoundingClientRect().width };
      });
      assert.deepEqual({ ...regions, safeWidth: undefined }, { topbar: "drag", brand: "drag", safe: "drag",
        back: "no-drag", search: "no-drag", theme: "no-drag", status: "no-drag", sidebar: "none", safeWidth: undefined });
      assert.ok(regions.safeWidth > 0, "macOS traffic-light safe strip must leave usable draggable area");
    };
    await verifyRegions();
    // Exercise actual Electron controls while preserving the rest of the business smoke.
    const theme = await page.locator("html").getAttribute("data-theme");
    await page.locator(".theme-toggle").click();
    await expect(page.locator("html")).toHaveAttribute("data-theme", theme === "dark" ? "light" : "dark");
    await page.locator(".theme-toggle").click();
    await page.getByRole("button", { name: "搜索或跳转" }).click();
    await expect(page.getByRole("dialog")).toBeVisible();
    await page.keyboard.press("Escape");
    await expect(page.getByRole("dialog")).not.toBeVisible();
    await nav("设置").click();
    await page.getByRole("button", { name: "后退", exact: true }).click();
    await expect(nav("总览")).toHaveAttribute("aria-current", "page");
    await page.getByRole("button", { name: "前进", exact: true }).click();
    await expect(nav("设置")).toHaveAttribute("aria-current", "page");
    await page.getByRole("button", { name: "后退", exact: true }).click();
    await desktop.evaluate(({ BrowserWindow }) => BrowserWindow.getAllWindows()[0].setSize(1000, 700));
    await expect.poll(() => page.evaluate(() => window.innerWidth)).toBeLessThanOrEqual(1000);
    await verifyRegions();
    await desktop.evaluate(({ BrowserWindow }, bounds) => BrowserWindow.getAllWindows()[0].setBounds(bounds), windowState.bounds);
    console.log("macOS native titlebar: drag and no-drag regions, navigation, theme, search, compact window passed");
  }
}

async function startPortable() {
  await nav("总览").click();
  const button = page.getByRole("button", { name: "启动便携式后端" });
  await expect(button).toBeEnabled({ timeout: 45_000 });
  await button.click();
  await expect(page.getByText("Service 已连接", { exact: true })).toBeVisible({ timeout: 60_000 });
  await expect.poll(async () => {
    const state = await status();
    return Boolean(!state.installed && state.portable?.owned && state.portable?.running);
  }, { timeout: 20_000 }).toBe(true);
  console.log("Portable backend ready");
}

async function assertStopped() {
  await expect.poll(portsFree, { timeout: 20_000, message: "HTTP and gRPC ports must be released" }).toBe(true);
}

async function closeDesktop() {
  await desktop.close();
  desktop = undefined;
  page = undefined;
  disposableProfileConfirmed = false;
  await assertStopped();
}

async function assertPersisted() {
  for (const [section, label] of [
    ["账号", "Portable QA HTTP"], ["消息", "Portable QA message"], ["受众", "Portable QA audience"],
    ["任务与调度", "Portable QA job"],
  ]) {
    await nav(section).click();
    const list = section === "任务与调度" ? page.getByRole("article") : page;
    await expect(list.getByText(label, { exact: true })).toBeVisible();
  }
  await nav("运行中心").click();
  const run = page.getByRole("button", { name: /Dry Run.*SUCCEEDED/ });
  await expect(run).toBeVisible();
  await run.click();
  await expect(page.locator(".run-detail-heading")).toContainText("Portable QA job");
  await expect(page.getByText("qa-1", { exact: true })).toBeVisible();
  await expect(page.getByText("qa-2", { exact: true })).toBeVisible();
  await expect(page.getByText("READY", { exact: true })).toBeVisible();
  console.log("Account, message, audience, job, completed Dry Run and exported artifact persist");
}

try {
  await launchDesktop();
  console.log("First launch: bundled backend detected (" + process.platform + ")");
  await startPortable();
  const webRoot = "http://127.0.0.1:18990";
  const webIndex = await fetch(webRoot, { signal: AbortSignal.timeout(10_000) });
  assert.ok(webIndex.ok, "Portable Service must host the bundled Web UI");
  assert.match(await webIndex.text(), /favicon\.ico/);
  for (const [path, classic] of [
    ["/brand/wepush-logo.png", "../../../../src/main/resources/icon/logo-128.png"],
    ["/favicon.ico", "../../../../icons/web/favicon.ico"],
  ]) {
    const response = await fetch(webRoot + path, { signal: AbortSignal.timeout(10_000) });
    assert.ok(response.ok, path);
    assert.deepEqual(Buffer.from(await response.arrayBuffer()), await readFile(new URL("../" + classic, import.meta.url)));
  }
  console.log("Service-hosted Web uses the exact Classic brand assets");
  await nav("Providers").click();
  await page.getByRole("button", { name: /HTTP wepush.http/ }).click();
  const base = page.locator("#schema-field-baseUrl");
  await expect(base).toBeVisible({ timeout: 10_000 });
  await page.getByLabel("账号名称").fill("Portable QA HTTP");
  await base.fill("https://example.invalid");
  await page.locator("#schema-field-auth").selectOption("0");
  // A background poll must not discard unsaved form data.
  await new Promise((done) => setTimeout(done, 6_000));
  await expect(base).toHaveValue("https://example.invalid");
  await page.getByRole("button", { name: "保存账号" }).click();
  await expect(page.getByText("账号 Portable QA HTTP 已保存，可以继续创建消息和受众。")).toBeVisible();
  console.log("Account: real Schema render and save passed");
  await nav("消息").click();
  await page.locator(".composer-panel select").first().selectOption("wepush.http", { timeout: 5_000 });
  await expect(page.locator("#schema-field-path")).toBeVisible();
  await page.getByLabel("名称", { exact: true }).fill("Portable QA message");
  await page.locator("#schema-field-path").fill("/dry-run-test");
  await page.locator("#schema-field-bodyTemplate").fill('{"message":"QA dry run"}');
  await page.getByRole("button", { name: "保存消息" }).click();
  await expect(page.getByText("Portable QA message", { exact: true })).toBeVisible();
  console.log("Message: real Schema render and save passed");
  await nav("受众").click();
  await page.getByLabel("名称", { exact: true }).fill("Portable QA audience");
  await page.locator('input[type=file]').setInputFiles({ name: "qa.csv", mimeType: "text/csv",
    buffer: Buffer.from("id,address\nqa-1,example.invalid\nqa-2,example.invalid\n") });
  await page.getByRole("button", { name: "上传并预览" }).click();
  await expect(page.getByRole("button", { name: "确认并生成 Snapshot" })).toBeEnabled();
  await page.getByRole("button", { name: "确认并生成 Snapshot" }).click();
  await expect(page.getByText("Portable QA audience", { exact: true })).toBeVisible();
  console.log("Audience: imported 2 test rows");
  await nav("任务与调度").click();
  await page.getByLabel("名称", { exact: true }).fill("Portable QA job");
  await expect(page.getByRole("button", { name: "保存任务" })).toBeEnabled();
  await page.getByRole("button", { name: "保存任务" }).click();
  await page.getByRole("button", { name: "Dry Run", exact: true }).click();
  await expect(page.getByRole("button", { name: /Dry Run.*SUCCEEDED/ })).toBeVisible({ timeout: 60_000 });
  await expect(page.getByText("DRY RUN", { exact: true })).toBeVisible();
  await expect(page.getByText("LIVE RUN", { exact: true })).toHaveCount(0);
  await expect(page.getByText("qa-1", { exact: true })).toBeVisible();
  await expect(page.getByText("qa-2", { exact: true })).toBeVisible();
  await page.getByRole("button", { name: "导出 CSV" }).click();
  await expect(page.getByText("READY", { exact: true })).toBeVisible();
  // Exercise the actual Electron download path (the native save chooser is directed
  // to a disposable file rather than the user's Downloads directory).
  const csvPath = join(downloads, "results.csv");
  await desktop.evaluate(({ session }, target) => {
    session.defaultSession.once("will-download", (_event, item) => item.setSavePath(target));
  }, csvPath);
  await page.getByRole("button", { name: "下载", exact: true }).click();
  await expect.poll(async () => {
    try {
      const rows = (await readFile(csvPath, "utf8")).trim().split(/\r?\n/);
      return rows.length === 3 && rows[0].startsWith("item_id,state,attempts") &&
        rows.some((row) => row.startsWith('"qa-1","SUCCEEDED",')) &&
        rows.some((row) => row.startsWith('"qa-2","SUCCEEDED",'));
    } catch { return false; }
  }, { timeout: 30_000, message: "Downloaded CSV must contain exactly the two successful Dry Run rows" }).toBe(true);
  console.log("Dry Run: 2 succeeded; exported and downloaded actual CSV");
  // Stop the owned backend while keeping the results page open to test SSE shutdown and stale status.
  const started = performance.now();
  const result = await page.evaluate(() => window.wepushDesktop.service.stop());
  assert.equal(result.ok, true, result.message);
  console.log("Shutdown ms:", Math.round(performance.now() - started));
  assert.ok(performance.now() - started < 20_000, "Shutdown was blocked by SSE");
  await expect(page.getByText("Service 未连接", { exact: true })).toBeVisible({ timeout: 12_000 });
  await assertStopped();
  let log = await readFile(join(profile, "portable-service", "service.log"), "utf8");
  assert.equal(log.split("Portable stdin control: graceful shutdown complete").length - 1, 1,
    "Explicit child stop must close the Spring context gracefully");
  console.log("Disconnected indicator refreshed, graceful stop and both backend ports released");

  // Use the real lifecycle panel and its actual IPC/filesystem implementation.
  // Only the OS-confirm and directory-picker responses are replaced inside the
  // disposable Electron process; no UI hook exposes a path to the renderer.
  await nav("设置").click();
  const controls = page.getByRole("group", { name: "便携式后端", exact: true });
  const systemControls = page.getByRole("group", { name: "系统服务", exact: true });
  const startHere = controls.getByRole("button", { name: "启动便携式后端", exact: true });
  await expect(controls.getByText("已停止", { exact: true })).toBeVisible();
  await expect(systemControls.getByText("未安装", { exact: true })).toBeVisible();
  await expect(startHere).toBeEnabled();
  await startHere.click();
  const stopHere = controls.getByRole("button", { name: "停止便携式后端", exact: true });
  await expect(stopHere).toBeEnabled({ timeout: 60_000 });
  await expect(controls.getByText("运行中", { exact: true })).toBeVisible();
  await expect(systemControls.getByRole("button", { name: "停止系统服务", exact: true })).toHaveCount(0);
  // Substitute only the user's confirm/dismiss response in this disposable UI,
  // not the Desktop bridge or backend. Cancellation must leave the child alive.
  await page.evaluate(() => { window.__qaOriginalConfirm = window.confirm; window.confirm = () => false; });
  await stopHere.click();
  assert.ok((await status()).portable?.owned);
  await page.evaluate(() => { window.confirm = () => true; });
  await stopHere.click();
  await expect(startHere).toBeEnabled({ timeout: 45_000 });
  await expect(controls.getByText("已停止", { exact: true })).toBeVisible();
  await assertStopped();
  await page.evaluate(() => { window.confirm = window.__qaOriginalConfirm; delete window.__qaOriginalConfirm; });
  const uiStopLog = await readFile(join(profile, "portable-service", "service.log"), "utf8");
  assert.equal(uiStopLog.split("Portable stdin control: graceful shutdown complete").length - 1, 2);
  console.log("Settings: same-card start/stop, cancellation, state and graceful port release passed");
  const lifecycle = page.getByRole("region", { name: "便携式后端与数据维护" });
  await expect(lifecycle).toBeVisible();
  const backupDest = join(profile, "qa-backups");
  await mkdir(backupDest);
  await desktop.evaluate(({ dialog }, path) => {
    globalThis.__wepushQaDialog = { confirm: dialog.showMessageBox, open: dialog.showOpenDialog };
    dialog.showMessageBox = async () => ({ response: 1 });
    dialog.showOpenDialog = async () => ({ canceled: false, filePaths: [path] });
  }, backupDest);
  try {
    await lifecycle.getByRole("button", { name: "一键备份" }).click();
    await expect(lifecycle.getByText(/备份已验证并保存/)).toBeVisible({ timeout: 60_000 });
    const [backup] = (await readdir(backupDest)).filter((name) => name.startsWith("wepush-next-portable-"));
    assert.ok(backup);
    const manifest = JSON.parse(await readFile(join(backupDest, backup, "manifest.json"), "utf8"));
    assert.ok(manifest.files.some((file) => file.path === "wepush-next.db"));
    assert.ok(manifest.files.some((file) => file.path === "secrets/master-key.json"));
    await writeFile(join(profile, "portable-service", "qa-post-backup-marker"), "keep only in pre-restore data");
    await desktop.evaluate(({ dialog }, path) => {
      dialog.showOpenDialog = async () => ({ canceled: false, filePaths: [path] });
    }, join(backupDest, backup));
    await lifecycle.getByRole("button", { name: "恢复便携备份" }).click();
    await expect(lifecycle.getByText(/恢复完成，旧数据保留/)).toBeVisible({ timeout: 60_000 });
    await assert.rejects(access(join(profile, "portable-service", "qa-post-backup-marker")));
    const recovery = (await readdir(profile)).find((name) => name.startsWith("portable-service.pre-restore-"));
    assert.ok(recovery);
    assert.equal(await readFile(join(profile, recovery, "qa-post-backup-marker"), "utf8"), "keep only in pre-restore data");
    console.log("Lifecycle UI backup and restore verified, original data retained");

    // A deliberately incomplete candidate in the isolated profile exercises the
    // rollback transaction without introducing any externally downloaded code.
    const candidate = join(profile, "wepush-next-99.99.99");
    await mkdir(join(candidate, "runtime", "bin"), { recursive: true });
    await mkdir(join(candidate, "lib"), { recursive: true });
    await writeFile(join(candidate, "lib", "wepush-next-service.jar"), "invalid test archive");
    await writeFile(join(candidate, "portable-control-stdin.version"), "1\n");
    const javaName = process.platform === "win32" ? "java.exe" : "java";
    const currentRoot = (await status()).portable.root;
    await cp(join(currentRoot, "runtime", "bin", javaName), join(candidate, "runtime", "bin", javaName), { dereference: true });
    await desktop.evaluate(({ dialog }, path) => {
      dialog.showOpenDialog = async () => ({ canceled: false, filePaths: [path] });
    }, candidate);
    await lifecycle.getByRole("button", { name: "选择新版后端并升级" }).click();
    await expect(lifecycle.getByText(/升级失败，已恢复原后端与升级前数据/)).toBeVisible({ timeout: 90_000 });
    const restoredState = await page.evaluate(() => window.wepushDesktop.lifecycle.state());
    assert.equal(restoredState.recoveryPending, false);
    assert.ok(await portsFree());
    const restoredRoot = (await status()).portable.root;
    assert.ok(restoredRoot.startsWith(join(profile, "portable-lifecycle", "backends")) ||
      (await realpath(restoredRoot)).startsWith(join(await realpath(profile), "portable-lifecycle", "backends")));
    assert.deepEqual(await readFile(join(restoredRoot, "lib", "wepush-next-service.jar")),
      await readFile(join(currentRoot, "lib", "wepush-next-service.jar")));
    expectedBackendRoot = restoredRoot;
    console.log("Invalid backend candidate fails safely and restores matching original backend/data");
  } finally {
    await desktop.evaluate(({ dialog }) => {
      dialog.showMessageBox = globalThis.__wepushQaDialog.confirm;
      dialog.showOpenDialog = globalThis.__wepushQaDialog.open;
      delete globalThis.__wepushQaDialog;
    });
  }

  // Close and relaunch the actual app with the same isolated profile, then start
  // the portable backend again and verify the complete workflow persisted.
  await closeDesktop();
  await launchDesktop();
  await startPortable();
  await assertPersisted();
  await checkNativePushWizard(page);

  // Unlike the first explicit stop, this closes the app while its Service is
  // running, exercising the actual before-quit lifecycle and child cleanup.
  const priorStops = (await readFile(join(profile, "portable-service", "service.log"), "utf8"))
    .split("Portable stdin control: graceful shutdown complete").length - 1;
  await closeDesktop();
  log = await readFile(join(profile, "portable-service", "service.log"), "utf8");
  assert.equal(log.split("Portable stdin control: graceful shutdown complete").length - 1, priorStops + 1,
    "App exit must gracefully close its owned child before completion");
  success = true;
  console.log("Native Electron, IPC and portable Service smoke passed; no real delivery");
} finally {
  try {
    if (desktop) {
      if (disposableProfileConfirmed && page && !page.isClosed()) {
        // Only stop the intended, owned portable child, never a system Service.
        const current = await status().catch(() => undefined);
        if (!current?.installed && current?.portable?.owned) {
          const result = await page.evaluate(() => window.wepushDesktop.service.stop()).catch(() => undefined);
          if (!result?.ok) console.error("Portable cleanup:", result?.message ?? "IPC unavailable");
        }
      }
      await closeDesktop();
    }
  } finally {
    if (success && await portsFree()) {
      await rm(profile, { recursive: true, force: true, maxRetries: 8, retryDelay: 250 });
      console.log("Disposable profile removed");
    } else {
      console.error("Disposable test profile retained for diagnostics:", profile);
      const log = await readFile(join(profile, "portable-service", "service.log"), "utf8").catch(() => "");
      if (log) console.error("Portable Service log tail:\n" + log.split(/\r?\n/).slice(-50).join("\n"));
    }
  }
}
