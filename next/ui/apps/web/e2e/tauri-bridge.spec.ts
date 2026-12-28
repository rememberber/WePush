import { expect, test } from "@playwright/test";

test("Tauri adapts the native dispatcher before React, supports dragging and guards interactive controls", async ({ page }) => {
  await page.addInitScript(() => {
    Object.defineProperty(navigator, "platform", { value: "MacIntel" });
    const calls: { command: string; args: unknown }[] = [];
    Object.assign(window, {
      isTauri: true,
      tauriCalls: calls,
      __TAURI_INTERNALS__: {
        metadata: { currentWindow: { label: "main" }, currentWebview: { label: "main" } },
        invoke: async (name: string, payload: { command?: string; args?: Record<string, unknown> }) => {
          const command = payload?.command ?? name;
          calls.push({ command, args: payload?.args ?? payload });
          switch (command) {
            case "token.load": return "isolated-token";
            case "service.status": return {
              installed: false, running: false, platform: "darwin", detail: "isolated test",
              portable: { available: true, owned: false, running: false, phase: "stopped", detail: "" },
            };
            case "updates.state": return {
              currentVersion: "1.7.0", status: "idle", preferences: { autoCheck: true, autoDownload: true },
              supported: true, preferencesConfigured: false,
            };
            case "lifecycle.state": return {
              preferences: { firstRunComplete: true, launchAtLogin: false, autoStartPortable: false },
              busy: false, stopped: true, ownedRunning: false, recoveryPending: false, rollbackAvailable: false,
              initialized: false, dataRoot: "/isolated", backupsRoot: "/isolated/backups", backendVersion: "1.7.0", ports: [],
            };
            case "service.startPortable": return { ok: true, message: "测试启动完成", output: "" };
            case "ai.install": return { ok: false, message: "测试安装未执行", output: "" };
            case "token.save": return undefined;
            case "token.clear": return undefined;
            case "desktop_ready": return undefined;
            case "app.openExternal": return undefined;
            case "plugin:window|start_dragging": return undefined;
            default: throw "unsupported test command";
          }
        },
      },
    });
  });
  const requests: string[] = [];
  await page.route("http://127.0.0.1:18990/**", async (route) => {
    requests.push(route.request().url());
    await route.fulfill({ status: 503, headers: { "access-control-allow-origin": "*" }, json: { message: "isolated offline Service" } });
  });
  await page.goto("/");
  await expect(page.locator(".app-shell")).toHaveAttribute("data-desktop-runtime", "tauri");
  await expect(page.locator(".sidebar-window-drag")).toBeVisible();
  await expect.poll(() => requests.length).toBeGreaterThan(0);
  const calls = () => page.evaluate(() => (window as unknown as { tauriCalls: { command: string; args?: unknown }[] }).tauriCalls);
  await expect.poll(async () => (await calls()).some((call) => call.command === "desktop_ready")).toBe(true);
  await page.locator(".sidebar-window-drag").click();
  await expect.poll(async () => (await calls()).filter((call) => call.command === "plugin:window|start_dragging").length).toBe(1);
  await page.getByRole("button", { name: "设置", exact: true }).click();
  await expect(page.getByLabel("Bearer Token")).toHaveValue("isolated-token");
  await expect(page.getByLabel("启动时及每 24 小时自动检查")).toBeChecked();
  await expect(page.getByLabel("后台自动下载（安装前仍需确认）")).toBeChecked();
  await expect(page.getByRole("region", { name: "自动更新设置" })).toHaveCount(0);
  await page.getByRole("link", { name: "GitHub 发行页" }).click();
  await expect.poll(async () => (await calls()).some((call) => call.command === "app.openExternal" &&
    JSON.stringify(call.args) === JSON.stringify({ url: "https://github.com/rememberber/WePush/releases" }))).toBe(true);
  await page.evaluate(() => {
    const anchor = document.createElement("a");
    anchor.href = "https://attacker.invalid/";
    anchor.target = "_blank";
    document.body.append(anchor); anchor.click(); anchor.remove();
  });
  expect((await calls()).filter((call) => call.command === "app.openExternal")).toHaveLength(1);
  await page.getByLabel("Bearer Token").fill("mock-new-token");
  await page.getByRole("button", { name: "保存并验证" }).click();
  await expect.poll(async () => (await calls()).some((call) => call.command === "token.save" &&
    JSON.stringify(call.args) === JSON.stringify({ token: "mock-new-token" }))).toBe(true);
  await expect.poll(() => page.evaluate(() => sessionStorage.getItem("wepush.apiToken"))).toBeNull();
  await page.getByRole("button", { name: "启动便携式后端", exact: true }).click();
  await expect(page.getByText("测试启动完成")).toBeVisible();
  await expect.poll(async () => (await calls()).filter((call) => call.command === "plugin:window|start_dragging").length).toBe(1);
});
