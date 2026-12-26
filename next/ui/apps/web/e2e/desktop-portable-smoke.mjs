// Exercises the built shared renderer against the actual portable backend via a test-only desktop bridge.
import { chromium, expect } from "@playwright/test";
import { preview } from "vite";
import { PortableService } from "../../desktop/src/main/portable-service.ts";
import assert from "node:assert/strict";
import { mkdtemp } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join, resolve } from "node:path";
import { createConnection } from "node:net";

const backendRoot = process.argv[2];
if (!backendRoot) throw new Error("Pass the root of a bundled or extracted portable backend");
const occupied = await new Promise((done) => {
  const socket = createConnection({ host: "127.0.0.1", port: 18990 });
  socket.once("connect", () => { socket.destroy(); done(true); });
  socket.once("error", () => done(false));
  socket.setTimeout(1000, () => { socket.destroy(); done(true); });
});
assert.equal(occupied, false, "Port 18990 must be unused for this isolated test");
const profile = await mkdtemp(join(tmpdir(), "wepush-desktop-e2e-"));
const service = new PortableService(profile, resolve(backendRoot));
const desktopProxy = { target: "http://127.0.0.1:18990", configure(proxy) {
  // Simulate the native Desktop origin on the dedicated test proxy only.
  proxy.on("proxyReq", (request) => request.setHeader("Origin", "wepush://app"));
} };
const server = await preview({ preview: { host: "127.0.0.1", port: 0,
  proxy: { "/api": desktopProxy, "/actuator": desktopProxy } } });
let browser;
try {
  browser = await chromium.launch({ headless: true, timeout: 20_000 });
  const page = await browser.newPage();
  page.on("pageerror", (error) => console.error("Renderer error:", error));
  await page.exposeFunction("qaStatus", async () => {
    const portable = await service.status();
    return { platform: process.platform, installed: false, running: portable.running, detail: portable.detail, portable };
  });
  await page.exposeFunction("qaStart", () => service.start());
  await page.exposeFunction("qaStop", () => service.stop());
  await page.addInitScript(() => {
    window.wepushDesktop = {
      platform: "darwin", versions: { chrome: "test", electron: "test" },
      token: { load: async () => "", save: async () => {}, clear: async () => {} },
      service: { status: () => window.qaStatus(), start: () => window.qaStart(),
        startPortable: () => window.qaStart(), stop: () => window.qaStop(), stopPortable: () => window.qaStop() },
    };
  });
  const port = server.httpServer.address().port;
  await page.goto("http://127.0.0.1:" + port, { timeout: 20_000 });
  const nav = (name) => page.getByRole("navigation", { name: "主导航" }).getByRole("button", { name, exact: true });
  await expect(page.getByRole("button", { name: "启动便携式后端" })).toBeEnabled({ timeout: 20_000 });
  console.log("First launch: bundled backend detected");
  await page.getByRole("button", { name: "启动便携式后端" }).click();
  await expect(page.getByText("Service 已连接", { exact: true })).toBeVisible({ timeout: 45_000 });
  console.log("Portable backend ready");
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
  await expect(page.getByRole("button", { name: /Dry Run.*SUCCEEDED/ })).toBeVisible({ timeout: 30_000 });
  await expect(page.getByText("qa-1", { exact: true })).toBeVisible();
  await expect(page.getByText("qa-2", { exact: true })).toBeVisible();
  await page.getByRole("button", { name: "导出 CSV" }).click();
  await expect(page.getByText("READY", { exact: true })).toBeVisible();
  console.log("Dry Run: 2 succeeded; export ready");
  // Stop the owned backend while keeping the results page open to test SSE shutdown and stale status.
  const started = performance.now();
  const result = await page.evaluate(() => window.wepushDesktop.service.stop());
  assert.equal(result.ok, true, result.message);
  console.log("Shutdown ms:", Math.round(performance.now() - started));
  assert.ok(performance.now() - started < 20_000, "Shutdown was blocked by SSE");
  await expect(page.getByText("Service 未连接", { exact: true })).toBeVisible({ timeout: 12_000 });
  console.log("Disconnected indicator refreshed");
  console.log("Shared renderer and actual portable Service smoke passed; no real delivery");
} finally {
  await browser?.close();
  await service.stop();
  await new Promise((done) => server.httpServer.close(done));
  console.log("Disposable test profile:", profile);
}
