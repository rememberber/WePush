import { expect, test, type Locator, type Page } from "@playwright/test";

const now = "2026-12-01T08:00:00Z";
type Role = "ADMIN" | "OPERATOR" | "VIEWER";

// Every API request is intercepted; no real Service, credential or recipient is used.
async function fixture(page: Page, role: Role) {
  const state = { unavailable: false, revoked: false, systemReads: 0, writes: [] as string[] };
  await page.addInitScript(() => {
    const fixture = window as unknown as { fixtureHidden: boolean };
    fixture.fixtureHidden = false;
    Object.defineProperty(document, "hidden", { configurable: true, get: () => fixture.fixtureHidden });
    Object.defineProperty(document, "visibilityState", { configurable: true, get: () => fixture.fixtureHidden ? "hidden" : "visible" });
  });
  await page.route("**/api/v1/**", async route => {
    const path = new URL(route.request().url()).pathname;
    const method = route.request().method();
    if (method !== "GET" && method !== "HEAD") {
      state.writes.push(method + " " + path);
      return route.fulfill({ status: 403, json: {} });
    }
    if (path.endsWith("/system/info")) state.systemReads++;
    if (state.unavailable) return route.abort("failed");
    if (state.revoked && path === "/api/v1/session") return route.fulfill({ status: 401, json: { message: "Synthetic revoked credential" } });
    if (path === "/api/v1/system/info") return route.fulfill({ json: { product: "WePush Next", version: "1.8.0", mode: "standalone", serverTime: now } });
    const workspace = { id: "ws_default", name: "Synthetic workspace", status: "ACTIVE", createdAt: now, version: 1, role };
    if (path === "/api/v1/session") return route.fulfill({ json: { securityEnabled: true, systemAdministrator: false,
      principalId: "synthetic", tokenId: "fixture-token", workspaces: [workspace] } });
    if (path === "/api/v1/providers" || path === "/api/v1/agents") return route.fulfill({ json: [] });
    if (path === "/api/v1/workspaces") return route.fulfill({ json: [workspace] });
    if (path.endsWith("/overview")) return route.fulfill({ json: { activeRuns: 0, totalRuns: 0, succeededRuns: 0,
      problemRuns: 0, active: [], recent: [], trend: [] } });
    if (path.endsWith("/accounts")) return route.fulfill({ json: { items: [{ id: "acc_fixture", name: "Synthetic account",
      status: "ACTIVE", providerId: "wepush.http", providerVersion: "0.1.0", configuration: {}, version: 0,
      createdAt: now, updatedAt: now }], page: { hasMore: false } } });
    return route.fulfill({ json: { items: [], page: { hasMore: false } } });
  });
  return state;
}
async function visibility(page: Page, hidden: boolean) {
  await page.evaluate(value => {
    (window as unknown as { fixtureHidden: boolean }).fixtureHidden = value;
    document.dispatchEvent(new Event("visibilitychange"));
  }, hidden);
}
async function blocked(locator: Locator) {
  // A role-inappropriate action can be hidden or deliberately disabled.
  await expect.poll(async () => !(await locator.isVisible()) || await locator.isDisabled()).toBe(true);
}

test("visible client suspends health checks while hidden, reconnects on resume and online, and invalidates revoked credentials", async ({ page }) => {
  const state = await fixture(page, "OPERATOR");
  const pill = page.locator(".connection-pill");
  await page.goto("/");
  await expect(pill).toHaveAttribute("aria-label", "Service 已连接");
  await page.getByRole("navigation", { name: "主导航" }).getByRole("button", { name: "账号", exact: true }).click();
  await expect(page.getByText("Synthetic account", { exact: true })).toBeVisible();
  const create = page.getByRole("button", { name: /新建账号/ });
  await expect(create).toBeEnabled();
  await visibility(page, true);
  await page.waitForTimeout(200); // let an already-started request settle/cancel
  const reads = state.systemReads;
  // Keep a complete polling interval hidden. This simulates visibility/sleep-resume
  // scheduling only; it never sleeps the physical device or changes its network.
  await page.waitForTimeout(5_700);
  expect(state.systemReads).toBe(reads);
  state.unavailable = true;
  await visibility(page, false);
  await expect(pill).toHaveAttribute("aria-label", "Service 未连接", { timeout: 3_000 });
  await blocked(create);
  await blocked(page.getByRole("button", { name: "停用", exact: true }));
  expect(state.writes).toEqual([]);
  state.unavailable = false;
  await page.evaluate(() => window.dispatchEvent(new Event("online")));
  await expect(pill).toHaveAttribute("aria-label", "Service 已连接", { timeout: 3_000 });
  await expect(create).toBeEnabled();
  expect(state.writes).toEqual([]);
  state.revoked = true;
  await visibility(page, true);
  await visibility(page, false);
  await expect(pill).toHaveAttribute("aria-label", "Service 未连接", { timeout: 3_000 });
  await expect(page.getByText("Synthetic account", { exact: true })).toHaveCount(0);
  await blocked(create);
  expect(state.writes).toEqual([]);
});

test("Viewer can inspect scoped account inventory but cannot create or mutate business resources", async ({ page }) => {
  const state = await fixture(page, "VIEWER");
  await page.goto("/");
  await expect(page.locator(".connection-pill")).toHaveAttribute("aria-label", "Service 已连接");
  const navigation = page.getByRole("navigation", { name: "主导航" });
  await expect(navigation.getByRole("button", { name: "新建推送", exact: true })).toHaveCount(0);
  await navigation.getByRole("button", { name: "账号", exact: true }).click();
  await expect(page.getByText("Synthetic account", { exact: true })).toBeVisible();
  await blocked(page.getByRole("button", { name: /新建账号/ }));
  for (const name of ["编辑", "测试", "停用", "归档", "认证熔断"]) {
    await blocked(page.getByRole("button", { name, exact: true }));
  }
  expect(state.writes).toEqual([]);
});
