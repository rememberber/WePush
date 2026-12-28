import { expect, test, type Route } from "@playwright/test";

const now = "2026-08-28T08:00:00Z";

test.beforeEach(async ({ page }) => {
  await page.route("**/api/v1/**", async (route) => respond(route));
});

test("loads the self-hosted workspace, discovers Providers and keeps browser tokens session-only", async ({ page }) => {
  await page.goto("/");
  await expect(page.getByText("开始使用 WePush Next")).toBeVisible();
  await expect(page.locator(".sidebar-window-drag")).toHaveCount(0);
  expect(await page.locator(".topbar").evaluate((element) => getComputedStyle(element).getPropertyValue("app-region"))).not.toBe("drag");
  await expect(page.getByText("Service 已连接")).toBeVisible();
  await expect(page.getByText("Standalone", { exact: true })).toBeVisible();

  await page.getByRole("navigation", { name: "主导航" }).getByRole("button", { name: "Providers", exact: true }).click();
  await expect(page.getByRole("heading", { name: "Providers", level: 2 })).toBeVisible();
  await expect(page.getByText("Local HTTP", { exact: true }).first()).toBeVisible();
  await expect(page.getByText("浏览器不会获得本机文件或服务管理权限")).toBeVisible();

  await page.getByRole("button", { name: "设置", exact: true }).click();
  await page.getByLabel("Bearer Token").fill("browser-session-token");
  await page.getByRole("button", { name: "保存并验证" }).click();
  await expect.poll(() => page.evaluate(() => sessionStorage.getItem("wepush.apiToken"))).toBe("browser-session-token");
  await expect.poll(() => page.evaluate(() => localStorage.getItem("wepush.apiToken"))).toBeNull();
  await page.reload();
  await page.getByRole("button", { name: "设置", exact: true }).click();
  await expect(page.getByLabel("Bearer Token")).toHaveValue("browser-session-token");
});

test("browser offers a downloadable AI installer and platform-specific command", async ({ page }) => {
  await page.goto("/");
  await page.getByRole("button", { name: "设置", exact: true }).click();
  await expect(page.getByRole("heading", { name: "AI 助手接入" })).toBeVisible();
  await expect(page.getByRole("button", { name: "一键接入 Codex" })).toHaveCount(0);
  await page.getByLabel("AI 助手连接的 Service URL").fill("https://push.example.com/wepush");
  await expect(page.locator(".ai-integration-output")).toContainText("--url 'https://push.example.com/wepush' --workspace 'ws_default'");
  await page.getByRole("combobox", { name: "终端", exact: true }).selectOption("powershell");
  await expect(page.locator(".ai-integration-output")).toContainText("--target codex");
  const download = page.waitForEvent("download");
  await page.getByRole("link", { name: "下载安装器" }).click();
  expect((await download).suggestedFilename()).toBe("wepush-ai.mjs");
  const response = await page.request.get("/ai/wepush-ai.mjs");
  expect(response.status()).toBe(200);
  expect(await response.text()).toContain("wepush_send_run");
});

test("desktop one-click entry passes the selected connection and reports install failures", async ({ page }) => {
  await page.addInitScript(() => {
    const state = window as unknown as { wepushDesktop: unknown; aiInstallCalls: unknown[] };
    state.aiInstallCalls = [];
    state.wepushDesktop = {
      platform: "darwin", versions: { chrome: "test", electron: "test" },
      token: { load: async () => "", save: async () => {}, clear: async () => {} },
      service: { status: async () => ({ installed: true, running: true, platform: "darwin", detail: "test" }) },
      ai: { install: async (target: string, url: string, workspace: string) => {
        state.aiInstallCalls.push({ target, url, workspace });
        return target === "skill" ? { ok: false, message: "已存在自定义 Skill；不会覆盖", output: "" }
          : { ok: true, message: "已安装 Codex MCP 和 WePush Skill", output: "/test/.codex/config.toml" };
      } },
    };
  });
  await page.goto("/");
  await page.getByRole("button", { name: "设置", exact: true }).click();
  await page.getByLabel("AI 助手连接的 Service URL").fill("http://127.0.0.1:18990");
  await page.getByRole("button", { name: "一键接入 Codex" }).click();
  await expect(page.getByRole("status")).toContainText("已安装 Codex MCP 和 WePush Skill");
  expect(await page.evaluate(() => (window as unknown as { aiInstallCalls: unknown[] }).aiInstallCalls)).toEqual([
    { target: "codex", url: "http://127.0.0.1:18990", workspace: "ws_default" },
  ]);
  await page.getByRole("button", { name: "仅安装 Skill", exact: true }).click();
  await expect(page.getByRole("status")).toContainText("已存在自定义 Skill；不会覆盖");
});

test("Desktop shows separate system and portable controls, with explicit targets and transition states", async ({ page }) => {
  await page.addInitScript(() => {
    const state = window as unknown as { wepushDesktop: unknown; serviceCalls: string[] };
    state.serviceCalls = [];
    let running = false;
    const operate = async (action: string, next: boolean) => {
      state.serviceCalls.push(action);
      await new Promise((done) => setTimeout(done, 900));
      running = next;
      return { ok: true, message: "操作完成", output: "" };
    };
    state.wepushDesktop = {
      platform: "darwin", versions: { chrome: "test", electron: "test" },
      token: { load: async () => "", save: async () => {}, clear: async () => {} },
      service: {
        status: async () => ({ installed: true, running, systemRunning: running, platform: "darwin", detail: "test",
          portable: { available: true, owned: false, running: false, phase: "stopped", detail: "" } }),
        startSystem: () => operate("startSystem", true), stopSystem: () => operate("stopSystem", false),
        startPortable: () => operate("startPortable", true), stopPortable: () => operate("stopPortable", false),
      },
    };
  });
  await page.goto("/");
  await page.getByRole("button", { name: "设置", exact: true }).click();
  const portable = page.getByRole("group", { name: "便携式后端", exact: true });
  const system = page.getByRole("group", { name: "系统服务", exact: true });
  const start = system.getByRole("button", { name: "启动系统服务", exact: true });
  const stop = system.getByRole("button", { name: "停止系统服务", exact: true });
  await expect(start).toBeEnabled();
  await expect(portable.getByRole("button", { name: "启动便携式后端", exact: true })).toBeDisabled();
  await start.click();
  await expect(system.getByText("启动中", { exact: true })).toBeVisible();
  await expect(system.getByRole("button", { name: "正在启动系统服务…" })).toBeDisabled();
  await expect(stop).toBeEnabled();
  await expect(system.getByText("运行中", { exact: true })).toBeVisible();
  page.once("dialog", (dialog) => dialog.dismiss());
  await stop.click();
  await expect(stop).toBeEnabled();
  page.once("dialog", (dialog) => dialog.accept());
  await stop.click();
  await expect(system.getByText("停止中", { exact: true })).toBeVisible();
  await expect(system.getByRole("button", { name: "正在停止系统服务…" })).toBeDisabled();
  await expect(start).toBeEnabled();
  await expect(system.getByText("已停止", { exact: true })).toBeVisible();
  expect(await page.evaluate(() => (window as unknown as { serviceCalls: string[] }).serviceCalls)).toEqual(["startSystem", "stopSystem"]);
  await expect(page.getByRole("button", { name: "停止 Service", exact: true })).toHaveCount(0);
});

test("Desktop portable control toggles in place, confirms shutdown and retains running state on failure", async ({ page }) => {
  await page.addInitScript(() => {
    const state = window as unknown as { wepushDesktop: unknown; portableCalls: string[]; failStop: boolean };
    state.portableCalls = [];
    state.failStop = true;
    let running = false;
    const operate = async (action: string, next: boolean) => {
      state.portableCalls.push(action);
      await new Promise((done) => setTimeout(done, 900));
      if (action === "stopPortable" && state.failStop) return { ok: false, message: "测试：停止失败", output: "" };
      running = next;
      return { ok: true, message: "操作完成", output: "" };
    };
    state.wepushDesktop = {
      platform: "darwin", versions: { chrome: "test", electron: "test" },
      token: { load: async () => "", save: async () => {}, clear: async () => {} },
      service: {
        status: async () => ({ installed: false, running, systemRunning: false, platform: "darwin", detail: "test",
          portable: { available: true, owned: running, running, phase: running ? "running" : "stopped", detail: "" } }),
        startPortable: () => operate("startPortable", true), stopPortable: () => operate("stopPortable", false),
        startSystem: () => operate("startSystem", true), stopSystem: () => operate("stopSystem", false),
      },
    };
  });
  await page.goto("/");
  await page.getByRole("button", { name: "设置", exact: true }).click();
  const portable = page.getByRole("group", { name: "便携式后端", exact: true });
  const system = page.getByRole("group", { name: "系统服务", exact: true });
  const start = portable.getByRole("button", { name: "启动便携式后端", exact: true });
  const stop = portable.getByRole("button", { name: "停止便携式后端", exact: true });
  await expect(start).toBeEnabled();
  await expect(portable.getByText("已停止", { exact: true })).toBeVisible();
  await expect(system.getByText("未安装", { exact: true })).toBeVisible();
  await start.click();
  await expect(portable.getByText("启动中", { exact: true })).toBeVisible();
  await expect(portable.getByRole("button", { name: "正在启动便携式后端…" })).toBeDisabled();
  await expect(stop).toBeEnabled();
  await expect(portable.getByText("运行中", { exact: true })).toBeVisible();
  page.once("dialog", dialog => dialog.dismiss());
  await stop.click();
  await expect(stop).toBeEnabled();
  page.once("dialog", dialog => dialog.accept());
  await stop.click();
  await expect(portable.getByText("停止中", { exact: true })).toBeVisible();
  await expect(portable.getByRole("button", { name: "正在停止便携式后端…" })).toBeDisabled();
  await expect(page.getByText("测试：停止失败", { exact: true })).toBeVisible();
  await expect(stop).toBeEnabled();
  await expect(portable.getByText("运行中", { exact: true })).toBeVisible();
  await page.evaluate(() => { (window as unknown as { failStop: boolean }).failStop = false; });
  page.once("dialog", dialog => dialog.accept());
  await stop.click();
  await expect(start).toBeEnabled();
  await expect(portable.getByText("已停止", { exact: true })).toBeVisible();
  expect(await page.evaluate(() => (window as unknown as { portableCalls: unknown[] }).portableCalls)).toEqual(["startPortable", "stopPortable", "stopPortable"]);
  await expect(system.getByRole("button", { name: /启动系统服务|停止系统服务/ })).toHaveCount(0);
});

async function respond(route: Route): Promise<void> {
  const url = new URL(route.request().url());
  const path = url.pathname;
  let body: unknown;
  // Keep this existing fixture as a 1.0 Service to verify backward compatibility.
  if (path === "/api/v1/session" || path.endsWith("/api-tokens/detailed")) { await route.fulfill({ status: 404, json: { message: "Not Found" } }); return; }
  if (path === "/api/v1/system/info") {
    body = { product: "WePush Next", version: "1.0.0", mode: "standalone", serverTime: now };
  } else if (path === "/api/v1/providers") {
    body = [{ providerId: "http", displayName: "Local HTTP", implementationVersion: "1.0.0", capabilities: ["DRY_RUN"], maximumConcurrency: 16,
      links: { accountSchema: "/api/v1/schemas/http-account", messageSchema: "/api/v1/schemas/http-message", recipientSchema: "/api/v1/schemas/http-recipient" } }];
  } else if (path === "/api/v1/schemas/http-account") {
    body = { type: "object", properties: { baseUrl: { type: "string", title: "Base URL", default: "http://127.0.0.1:8080" } }, required: ["baseUrl"] };
  } else if (path === "/api/v1/agents") {
    body = [];
  } else if (path === "/api/v1/workspaces") {
    body = [{ id: "ws_default", name: "Local workspace", status: "ACTIVE", createdAt: now, version: 1 }];
  } else if (path.endsWith("/overview")) {
    body = { activeRuns: 0, totalRuns: 0, succeededRuns: 0, problemRuns: 0, active: [], recent: [], trend: [] };
  } else if (path.endsWith("/api-tokens")) {
    body = [];
  } else if (path.includes("/audit-events")) {
    body = { items: [], page: { hasMore: false } };
  } else {
    body = { items: [], page: { hasMore: false } };
  }
  await route.fulfill({ status: 200, contentType: "application/json", body: JSON.stringify(body) });
}

test("uses Classic branding and real keyboard page navigation in a narrow dark viewport", async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto("/");
  await expect(page.locator(".connection-pill")).toHaveAttribute("aria-label", "Service 已连接");
  await expect(page.locator(".connection-pill")).toBeVisible();
  const logo = page.getByRole("img", { name: "WePush Logo" });
  await expect(logo).toBeVisible();
  expect(await logo.evaluate((img: HTMLImageElement) => img.naturalWidth)).toBe(128);
  const favicon = await page.request.get("/favicon.ico");
  expect(favicon.ok()).toBeTruthy();
  expect((await favicon.body()).byteLength).toBeGreaterThan(0);
  const nav = page.getByRole("navigation", { name: "主导航" });
  await expect(nav.getByRole("button", { name: "总览", exact: true })).toHaveAttribute("aria-current", "page");
  await page.getByRole("button", { name: "搜索或跳转", exact: true }).click();
  await expect(page.getByRole("dialog")).toBeVisible();
  await page.getByRole("textbox", { name: "搜索页面" }).fill("provider");
  await page.keyboard.press("Enter");
  await expect(nav.getByRole("button", { name: "Providers", exact: true })).toHaveAttribute("aria-current", "page");
  await page.getByRole("button", { name: "切换到深色主题" }).click();
  await expect(page.locator("html")).toHaveAttribute("data-theme", "dark");
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
  await page.setViewportSize({ width: 1360, height: 860 });
  await page.getByRole("button", { name: "后退", exact: true }).click();
  await expect(nav.getByRole("button", { name: "总览", exact: true })).toHaveAttribute("aria-current", "page");
  await page.getByRole("button", { name: "前进", exact: true }).click();
  await expect(nav.getByRole("button", { name: "Providers", exact: true })).toHaveAttribute("aria-current", "page");
  await page.keyboard.press("Control+k");
  await expect(page.getByRole("dialog")).toBeVisible();
  await page.keyboard.press("Escape");
  await expect(page.getByRole("dialog")).not.toBeVisible();
});

test("Web update checking is opt-in, shows stable Service update, and never installs from the browser", async ({ page }) => {
  let checks = 0;
  await page.route("**/api/v1/system/version-check", async (route) => {
    checks += 1;
    await route.fulfill({ json: { successful: true, currentVersion: "1.3.2", latestVersion: "1.3.3",
      updateAvailable: true, releaseUrl: "https://github.com/rememberber/WePush/releases/tag/next-v1.3.3",
      checkedAt: now, diagnostic: "" } });
  });
  await page.goto("/");
  await expect(page.getByText("Service 已连接")).toBeVisible();
  await page.getByRole("button", { name: "设置", exact: true }).click();
  const checkbox = page.getByLabel("自动检查 Service 新版本（每 24 小时）");
  await expect(checkbox).not.toBeChecked();
  expect(checks).toBe(0);
  await checkbox.check();
  await expect(page.locator(".update-notice")).toContainText("Next 1.3.3");
  await expect(page.getByRole("link", { name: "查看发行版及下载" })).toHaveAttribute("href", /next-v1\.3\.3$/);
  await expect(page.getByRole("button", { name: "退出并自动安装" })).toHaveCount(0);
  expect(checks).toBe(1);
  await page.reload();
  await page.getByRole("button", { name: "设置", exact: true }).click();
  await expect(checkbox).toBeChecked();
  await expect.poll(() => checks).toBe(2);
  await checkbox.uncheck();
  await page.reload();
  await page.getByRole("button", { name: "设置", exact: true }).click();
  await expect(checkbox).not.toBeChecked();
  expect(checks).toBe(2);
});

test("Desktop update UI works with Service offline, reports download progress and requires explicit install action", async ({ page }) => {
  await page.route("**/api/v1/**", (route) => route.abort());
  await page.addInitScript(() => {
    const app = window as unknown as { wepushDesktop: unknown; installs: number };
    app.installs = 0;
    let state = { currentVersion: "1.3.2", latestVersion: "1.3.3",
      status: "idle", preferences: { autoCheck: false, autoDownload: false }, supported: true,
      fileName: "wepush-next-desktop-1.3.3-macos-arm64.zip", percent: 0,
      releaseUrl: "https://github.com/rememberber/WePush/releases/tag/next-v1.3.3" };
    app.wepushDesktop = {
      platform: "darwin", versions: { chrome: "test", electron: "test" },
      token: { load: async () => "", save: async () => {}, clear: async () => {} },
      service: { status: async () => ({ installed: false, running: false, platform: "darwin", detail: "offline" }) },
      updates: {
        state: async () => ({ ...state }),
        preferences: async (preferences: typeof state.preferences) => (state = { ...state, preferences, status: "available" }),
        check: async () => (state = { ...state, status: "available" }),
        download: async () => {
          state = { ...state, status: "downloading", percent: 45 };
          await new Promise((done) => setTimeout(done, 1400));
          return (state = { ...state, status: "ready", percent: 100 });
        },
        install: async () => { app.installs += 1; return state; },
        reveal: async () => {},
      },
    };
  });
  await page.goto("/");
  await page.getByRole("button", { name: "设置", exact: true }).click();
  await expect(page.getByRole("button", { name: "检查 Desktop 更新" })).toBeEnabled();
  await page.getByRole("button", { name: "检查 Desktop 更新" }).click();
  await expect(page.locator(".update-notice")).toContainText("Next 1.3.3");
  await page.getByRole("button", { name: "下载更新", exact: true }).click();
  await expect(page.getByRole("progressbar", { name: "更新下载进度" })).toBeVisible();
  await expect(page.getByRole("button", { name: "退出并自动安装" })).toBeEnabled();
  expect(await page.evaluate(() => (window as unknown as { installs: number }).installs)).toBe(0);
  await page.getByRole("button", { name: "退出并自动安装" }).click();
  expect(await page.evaluate(() => (window as unknown as { installs: number }).installs)).toBe(1);
});


test("rejected replacement Token does not alter saved credentials or verified identity", async ({ page }) => {
  await page.addInitScript(() => sessionStorage.setItem("wepush.apiToken", "synthetic-old-token"));
  await page.route("**/api/v1/**", async (route) => {
    if (route.request().headers()["authorization"] === "Bearer synthetic-invalid-token") {
      return route.fulfill({ status: 401, json: { error: "fixture rejected" } });
    }
    return respond(route);
  });
  await page.goto("/");
  await expect(page.locator(".connection-pill")).toHaveAttribute("aria-label", "Service 已连接");
  await page.getByRole("button", { name: "设置", exact: true }).click();
  await page.getByLabel("Bearer Token").fill("synthetic-invalid-token");
  await page.getByRole("button", { name: "保存并验证" }).click();
  await expect(page.getByText(/HTTP 401/)).toBeVisible();
  await expect.poll(() => page.evaluate(() => sessionStorage.getItem("wepush.apiToken"))).toBe("synthetic-old-token");
  await expect(page.locator(".connection-pill")).toHaveAttribute("aria-label", "Service 已连接");
});
