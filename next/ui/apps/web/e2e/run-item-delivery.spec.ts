import { expect, test } from "@playwright/test";

const now = "2026-12-26T00:00:00Z";
const workspace = "ws_default";
const result = {
  attempts: 1, state: "SUCCEEDED", providerCode: "OK", diagnostic: "",
  externalRequestId: "", completedAt: now, metadata: {},
};
const run = {
  workspaceId: workspace, jobId: "job-fixture", jobName: "Fixture",
  state: "SUCCEEDED", createdAt: now, counters: {
    total: 2, succeeded: 2, failed: 0, unknown: 0, unsent: 0, skipped: 0, retried: 0,
  }, links: {},
};

test("run result rendering separates acceptance, delivery and dry-run with legacy fallback", async ({ page }) => {
  await page.route("**/api/v1/**", async route => {
    const path = new URL(route.request().url()).pathname;
    const pageOf = (items: unknown[]) => ({ items, page: { hasMore: false } });
    if (path.endsWith("/session")) return await route.fulfill({ status: 404, json: { message: "legacy" } });
    if (path.endsWith("/events")) return await route.fulfill({ status: 200, contentType: "text/event-stream", body: "" });
    let body: unknown = pageOf([]);
    if (path.endsWith("/system/info")) body = { product: "WePush Next", version: "1.5.0", mode: "standalone", serverTime: now };
    else if (path.endsWith("/providers") || path.endsWith("/agents") || path.endsWith("/artifacts")) body = [];
    else if (path.endsWith("/workspaces")) body = [{ id: workspace, name: "Local", status: "ACTIVE", createdAt: now, version: 1 }];
    else if (path.endsWith("/overview")) body = { activeRuns: 0, totalRuns: 2, succeededRuns: 2, problemRuns: 0, active: [], recent: [], trend: [] };
    else if (path.endsWith("/runs")) body = pageOf([
      { ...run, id: "live-fixture", dryRun: false }, { ...run, id: "dry-fixture", dryRun: true },
    ]);
    else if (path.endsWith("/runs/live-fixture/items")) body = pageOf([
      { ...result, runId: "live-fixture", itemId: "new-receipt", submissionStatus: "ACCEPTED", deliveryStatus: "NOT_VERIFIED", receiptReference: "receipt_123" },
      { ...result, runId: "live-fixture", itemId: "legacy-receipt" },
    ]);
    else if (path.endsWith("/runs/dry-fixture/items")) body = pageOf([{ ...result, runId: "dry-fixture", itemId: "dry-receipt" }]);
    await route.fulfill({ json: body });
  });
  await page.goto("/");
  await expect(page.getByText("Service 已连接", { exact: true })).toBeVisible();
  await page.getByRole("navigation", { name: "主导航" }).getByRole("button", { name: /^运行中心(?: \d+)?$/ }).click();
  const newResult = page.locator(".result-row--run").filter({ hasText: "new-receipt" });
  const legacyResult = page.locator(".result-row--run").filter({ hasText: "legacy-receipt" });
  await expect(newResult).toContainText("渠道受理");
  await expect(newResult).toContainText("未验证送达");
  await expect(newResult).toContainText("回执编号：receipt_123");
  await expect(legacyResult).toContainText("未验证送达");
  await expect(legacyResult).not.toContainText("回执编号");
  await page.getByRole("button", { name: /Dry Run.*dry-fixture/ }).click();
  const dryResult = page.locator(".result-row--run").filter({ hasText: "dry-receipt" });
  await expect(dryResult).toContainText("试运行通过");
  await expect(dryResult).toContainText("不涉及送达");
  await expect(dryResult).not.toContainText("渠道受理");
});

test("receipt queries update delivery only and UNKNOWN is reconcile-only", async ({ page }) => {
  const writes: Array<{ path: string; body: unknown; key?: string }> = [];
  let checked = false;
  let retries = 0;
  await page.route("**/api/v1/**", async route => {
    const request = route.request();
    const path = new URL(request.url()).pathname;
    const pageOf = (items: unknown[]) => ({ items, page: { hasMore: false } });
    const identity = { id: workspace, name: "Local", status: "ACTIVE", createdAt: now, version: 1, role: "OPERATOR" };
    if (path.endsWith("/session")) return route.fulfill({ json: { securityEnabled: true, systemAdministrator: false, principalId: "principal_fixture", tokenId: "fixture-token", workspaces: [identity] } });
    if (path.endsWith("/events")) return route.fulfill({ status: 200, contentType: "text/event-stream", body: "" });
    let body: unknown = pageOf([]);
    if (path.endsWith("/system/info")) body = { product: "WePush Next", version: "1.6.0", mode: "standalone", serverTime: now };
    else if (path.endsWith("/providers") || path.endsWith("/agents") || path.endsWith("/artifacts")) body = [];
    else if (path.endsWith("/workspaces")) body = [identity];
    else if (path.endsWith("/overview")) body = { activeRuns: 0, totalRuns: 1, succeededRuns: 0, problemRuns: 1, active: [], recent: [], trend: [] };
    else if (path.endsWith("/runs")) body = pageOf([{ ...run, id: "live-fixture", dryRun: false, state: "PARTIAL",
      counters: { ...run.counters, total: 3, succeeded: 1, failed: 1, unknown: 1 } }]);
    else if (path.endsWith("/runs/live-fixture/items")) body = pageOf([
      { ...result, runId: "live-fixture", itemId: "receipt-fixture", providerCode: "ALIYUN_OK", submissionStatus: "ACCEPTED",
        deliveryStatus: checked ? "DELIVERED" : "NOT_VERIFIED", deliveryCheckedAt: checked ? now : undefined, receiptReference: "biz-fixture" },
      { ...result, runId: "live-fixture", itemId: "unknown-fixture", state: "UNKNOWN", submissionStatus: "UNKNOWN", deliveryStatus: "UNKNOWN" },
    ]);
    else if (path.endsWith("/receipt-check")) {
      writes.push({ path, body: request.postDataJSON() });
      checked = true; body = { deliveryStatus: "DELIVERED", checkedAt: now };
    } else if (path.endsWith("/retry-confirmation")) {
      const data = request.postDataJSON();
      writes.push({ path, body: data });
      body = { sourceRunId: "live-fixture", states: data.states, key: "fixture", itemCount: 1, expiresAt: now, confirmationToken: "fixture-confirmation" };
    } else if (path.endsWith("/retries")) {
      writes.push({ path, body: request.postDataJSON(), key: request.headers()["idempotency-key"] });
      retries++;
      return route.fulfill({ status: 503, json: { message: "模拟丢失响应" } });
    }
    return route.fulfill({ json: body });
  });
  await page.goto("/");
  await expect(page.getByText("Service 已连接", { exact: true })).toBeVisible();
  await page.getByRole("navigation", { name: "主导航" }).getByRole("button", { name: /^运行中心(?: \d+)?$/ }).click();
  const item = page.locator(".result-row--run").filter({ hasText: "receipt-fixture" });
  await expect(item).toContainText("未验证送达");
  await item.getByRole("button", { name: "查询短信回执" }).click();
  await expect(item).toContainText("渠道回执：已送达");
  await expect(item).toContainText("渠道受理");
  await expect(item).toContainText("SUCCEEDED");
  expect(writes[0].body).toEqual({ itemId: "receipt-fixture" });
  await page.getByRole("button", { name: "重发失败或未发送项" }).click();
  await expect(page.getByText("状态: FAILED, UNSENT", { exact: true })).toBeVisible();
  expect(writes[1].body).toEqual({ states: ["FAILED", "UNSENT"] });
  await page.getByRole("button", { name: "取消", exact: true }).click();
  await page.getByRole("button", { name: "查看未知项并核对" }).click();
  await expect(page.locator(".result-row--run").filter({ hasText: "unknown-fixture" })).toBeVisible();
  await expect(item).toHaveCount(0);
  await expect(page.getByRole("button", { name: "核对后重发未知项" })).toHaveCount(0);
  expect(writes.length).toBe(2);
  await page.getByRole("button", { name: "重发失败或未发送项" }).click();
  await expect(page.getByText("状态: FAILED, UNSENT", { exact: true })).toBeVisible();
  expect(writes[2].body).toEqual({ states: ["FAILED", "UNSENT"] });
  // Simulated responses only. A lost response must not change idempotency key.
  await page.getByRole("button", { name: "确认重发", exact: true }).click();
  await expect(page.getByText(/再次确认将复用本次请求编号/)).toBeVisible();
  await page.getByRole("button", { name: "确认重发", exact: true }).click();
  await expect.poll(() => retries).toBe(2);
  expect(writes[3].key).toBeTruthy();
  expect(writes[3].key).toBe(writes[4].key);
});
