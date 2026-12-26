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
