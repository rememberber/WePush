import { expect, test, type Page } from "@playwright/test";
import { readFileSync } from "node:fs";
const contract = readFileSync(new URL("../../../../service/service-api/src/main/resources/openapi/openapi.yaml", import.meta.url), "utf8");
const stamp = "2026-12-26T00:00:00Z";
const workspace = "ws_blue";
const account = { id: "account_long_identifier_for_layout_only", name: "Synthetic account with long display name", providerId: "wepush.http", providerVersion: "0.1.0", status: "DISABLED" };
const run = (id: string, jobName: string) => ({ id, workspaceId: workspace, jobId: "job-1", jobName, state: "SUCCEEDED", stateReason: "", dryRun: true, counters: { total: 2, succeeded: 2, failed: 0, unknown: 0, unsent: 0, skipped: 0, retried: 0 }, createdAt: stamp, updatedAt: stamp, version: 1, links: {} });
const latest = run("run-latest", "Latest synthetic run"), exact = run("run-exact-id", "Exact synthetic run");
async function fixture(page: Page, role: "VIEWER" | "OPERATOR") {
  const calls: Array<{ method: string; path: string }> = [];
  await page.addInitScript(() => {
    sessionStorage.setItem("wepush.apiToken", "synthetic-secret-test-token");
    Object.defineProperty(navigator, "clipboard", { value: { writeText: (text: string) => { (window as unknown as { copiedCurl: string }).copiedCurl = text; return Promise.resolve(); } }, configurable: true });
  });
  await page.route("**/openapi.yaml", (route) => route.fulfill({ body: contract, contentType: "application/yaml" }));
  await page.route("**/api/v1/**", async (route) => {
    const path = new URL(route.request().url()).pathname;
    const method = route.request().method(); calls.push({ method, path });
    let result: unknown = { items: [], page: { hasMore: false } };
    if (path.endsWith("/system/info")) result = { product: "WePush Next", version: "1.8.0", mode: "standalone", serverTime: stamp };
    else if (path.endsWith("/session")) result = { principalId: "fixture", tokenId: "test", systemAdministrator: false, securityEnabled: true, workspaces: [{ id: workspace, name: "Blue workspace", role }] };
    else if (path.endsWith("/providers")) result = [];
    else if (path.endsWith("/overview")) result = { activeRuns: 0, totalRuns: 2, succeededRuns: 2, problemRuns: 0, active: [], recent: [exact], trend: [] };
    else if (path.endsWith("/accounts")) result = { items: [account], page: { hasMore: false } };
    else if (path.endsWith("/runs")) result = { items: [latest, exact], page: { hasMore: false } };
    else if (path.endsWith("/runs/run-exact-id")) result = exact;
    else if (path.endsWith("/artifacts")) result = [];
    else if (path.endsWith("/events")) return route.fulfill({ status: 200, body: "", contentType: "text/event-stream" });
    if (method !== "GET") return route.fulfill({ status: 403, json: { error: "test rejects every write" } });
    await route.fulfill({ json: result });
  });
  return calls;
}
for (const width of [1360, 920, 390]) {
  test(`P2 resource and API layout at ${width}px`, async ({ page }) => {
    const calls = await fixture(page, "VIEWER");
    await page.setViewportSize({ width, height: 760 });
    await page.goto("/");
    await expect(page.getByRole("button", { name: /Service 运行中/ })).toBeVisible();
    const practice = page.locator(".overview-practice-toggle");
    await expect(practice).toHaveAttribute("aria-expanded", "false");
    await practice.click();
    await expect(practice).toHaveAttribute("aria-expanded", "true");
    await expect(page.getByRole("button", { name: "创建示例并仅演练" })).toBeDisabled();
    await practice.click();
    await page.getByRole("button", { name: "账号", exact: true }).click();
    await expect(page.locator(".account-list-page .resource-row").last()).toContainText("已停用");
    await expect(page.getByRole("button", { name: "＋ 新建账号" })).toHaveCount(0);
    await expect(page.getByRole("button", { name: "测试", exact: true })).toHaveCount(0);
    expect(await page.locator(".account-list-page .resource-table").evaluate(el => el.scrollWidth <= el.clientWidth + 1)).toBe(true);
    await page.getByRole("button", { name: "API 文档", exact: true }).click();
    await expect(page.getByText("Service 实时契约")).toBeVisible();
    const search = page.getByRole("textbox", { name: "筛选接口" });
    await search.fill("list accounts");
    await expect(page.locator(".endpoint-item")).toHaveCount(1);
    await page.locator(".endpoint-item").click();
    await expect(page.getByRole("textbox", { name: "请求路径" })).toHaveValue(`/api/v1/workspaces/${workspace}/accounts`);
    const send = page.getByRole("button", { name: "发送请求" });
    await expect(send).toBeEnabled();
    await page.getByRole("textbox", { name: "请求路径" }).fill("/api/v1/workspaces/ws_default/accounts");
    await expect(send).toBeDisabled();
    await page.getByRole("textbox", { name: "请求路径" }).fill(`/api/v1/workspaces/${workspace}/accounts?name=synthetic-secret-query`);
    await page.getByRole("button", { name: "复制 cURL" }).click();
    const copied = await page.evaluate(() => (window as unknown as { copiedCurl: string }).copiedCurl);
    expect(copied).toContain("YOUR_API_TOKEN"); expect(copied).not.toContain("synthetic-secret");
    await send.click();
    await expect(page.locator(".response-body")).toContainText("Synthetic account");
    await search.fill("create schedule");
    await expect(page.locator(".endpoint-item")).toHaveCount(1);
    await page.locator(".endpoint-item").click();
    await expect(send).toBeDisabled();
    await expect(page.locator(".api-access-note")).toContainText("只读");
    await search.fill("no-match-here");
    await expect(page.getByText("没有匹配的接口。")).toBeVisible();
    await page.getByRole("button", { name: "清除筛选" }).click();
    await expect(page.locator(".endpoint-item").count()).resolves.toBeGreaterThan(60);
    expect(await page.locator(".api-docs-page").evaluate(el => el.scrollWidth <= el.clientWidth + 1)).toBe(true);
    expect(calls.every((call) => call.method === "GET")).toBe(true);
  });
}
test("overview recent run opens exact run, accounts show compact actions for operator", async ({ page }) => {
  const calls = await fixture(page, "OPERATOR");
  await page.setViewportSize({ width: 1360, height: 820 });
  await page.goto("/");
  await page.getByRole("button", { name: /查看运行 Exact synthetic run run-exact-id/ }).click();
  await expect.poll(() => calls.some((call) => call.path.includes("/runs/run-exact-id/"))).toBe(true);
  await page.getByRole("button", { name: "账号", exact: true }).click();
  await expect(page.getByRole("button", { name: "＋ 新建账号" })).toBeVisible();
  const row = page.locator(".account-list-page .resource-row").last();
  const geometry = await row.locator(".account-row-actions").evaluate(el => {
    const [a, b] = Array.from(el.querySelectorAll("button")).map(btn => btn.getBoundingClientRect());
    return a?.top === b?.top && (a?.right ?? 0) <= (b?.left ?? -1);
  });
  expect(geometry).toBe(true);
  await row.getByLabel(/更多操作/).click();
  await expect(row.getByRole("button", { name: "启用", exact: true })).toBeVisible();
  expect(calls.every((call) => call.method === "GET")).toBe(true);
});
