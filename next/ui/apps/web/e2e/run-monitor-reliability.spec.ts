import { expect, test, type Page, type Route } from "@playwright/test";

const workspaceId = "ws_default";
const now = "2026-12-26T00:00:00Z";
const counters = { total: 2, succeeded: 1, failed: 1, unknown: 0, unsent: 0, skipped: 0, retried: 0 };
const pageOf = (items: unknown[], nextCursor?: string) => ({ items, page: { hasMore: Boolean(nextCursor), nextCursor } });
const run = (id: string, state: string) => ({ id, workspaceId, jobId: "job-fixture", jobName: id,
  state, dryRun: true, createdAt: now, version: 1, counters, links: {} });
const item = (runId: string, itemId: string, state = "SUCCEEDED") => ({ runId, itemId, state, attempts: 1,
  providerCode: "FIXTURE", diagnostic: "", externalRequestId: "", completedAt: now, metadata: {} });

async function setup(page: Page, respond: (route: Route, url: URL) => Promise<boolean>,
  role = "OPERATOR", navigateToRuns = true) {
  const identity = { id: workspaceId, name: "Local", status: "ACTIVE", createdAt: now, version: 1, role };
  await page.route("**/api/v1/**", async route => {
    const url = new URL(route.request().url());
    if (await respond(route, url)) return;
    const path = url.pathname;
    let body: unknown = pageOf([]);
    if (path.endsWith("/session")) body = { securityEnabled: true, systemAdministrator: false,
      principalId: "fixture", tokenId: "fixture", workspaces: [identity] };
    else if (path.endsWith("/system/info")) body = { product: "WePush Next", version: "1.8.0", mode: "standalone", serverTime: now };
    else if (path.endsWith("/providers") || path.endsWith("/agents") || path.endsWith("/artifacts")) body = [];
    else if (path.endsWith("/workspaces")) body = [identity];
    else if (path.endsWith("/overview")) body = { activeRuns: 0, totalRuns: 2, succeededRuns: 1,
      problemRuns: 1, active: [], recent: [], trend: [] };
    await route.fulfill({ json: body });
  });
  await page.goto("/");
  await expect(page.getByText("Service 已连接", { exact: true })).toBeVisible();
  if (navigateToRuns) await page.getByRole("navigation", { name: "主导航" }).getByRole("button", { name: /^运行中心(?: \d+)?$/ }).click();
}

test("normal SSE EOF is bounded, resumes sequence, and terminal replay stops", async ({ page }) => {
  const headers: string[] = [];
  let ended = false;
  await setup(page, async (route, url) => {
    if (url.pathname.endsWith("/runs")) { await route.fulfill({ json: pageOf([run("fixture-sse", ended ? "SUCCEEDED" : "RUNNING")]) }); return true; }
    if (url.pathname.endsWith("/events")) {
      headers.push(route.request().headers()["last-event-id"] ?? "");
      const body = headers.length === 1 ? "id: 1\nevent: PROGRESS\ndata: {\"done\":1}\n\n" :
        headers.length === 2 ? "id: 1\nevent: PROGRESS\ndata: {}\n\nid: 2\nevent: PROGRESS\ndata: {\"done\":2}\n\n" :
          ended ? "id: 3\nevent: RUN_FINALIZED\ndata: {}\n\n" : "";
      await route.fulfill({ contentType: "text/event-stream", body }); return true;
    }
    return false;
  });
  await expect(page.locator(".event-timeline article")).toHaveCount(2);
  await page.waitForTimeout(1_500);
  // Former loop performed thousands of requests in this window.
  console.log("Normal EOF reconnects by first 1.5-second observation:", headers.length);
  expect(headers.length).toBeLessThanOrEqual(5);
  expect(headers[0]).toBe("");
  expect(headers[1]).toBe("1");
  expect(headers.slice(2).every(value => value === "2")).toBe(true);
  ended = true;
  await expect(page.locator(".run-detail-heading")).toContainText("SUCCEEDED");
  // A terminal snapshot stops the reconnect loop even if no final event is
  // delivered before the next reconnect delay expires.
  await page.waitForTimeout(4_500);
  const atTerminal = headers.length;
  await page.waitForTimeout(1_600);
  expect(headers.length).toBe(atTerminal);
});

test("loaded run/item pages survive polling and old selected run replies cannot overwrite", async ({ page }) => {
  let firstItems = 0;
  let late = false;
  let headUpdated = false;
  await setup(page, async (route, url) => {
    const path = url.pathname;
    const cursor = url.searchParams.get("cursor");
    if (path.endsWith("/runs")) {
      await route.fulfill({ json: cursor ? pageOf([run("fixture-b", "SUCCEEDED")]) : pageOf([run("fixture-a", "RUNNING")], "run-page-two") }); return true;
    }
    if (path.endsWith("/events")) { await route.fulfill({ contentType: "text/event-stream", body: "" }); return true; }
    if (path.endsWith("/fixture-a/items")) {
      if (!cursor) firstItems++;
      if (late) {
        await new Promise(resolve => setTimeout(resolve, 1100));
        await route.fulfill({ json: pageOf([item("fixture-a", "late-old-item")]) }).catch(() => undefined);
        return true;
      }
      await route.fulfill({ json: cursor ? pageOf([item("fixture-a", "item-two", "FAILED")]) :
        pageOf([item("fixture-a", headUpdated ? "item-one-refreshed" : "item-one")], "item-page-two") }); return true;
    }
    if (path.endsWith("/fixture-b/items")) {
      await route.fulfill({ json: pageOf([item("fixture-b", "new-selected-item")]) }); return true;
    }
    return false;
  });
  await expect(page.getByText("item-one", { exact: true })).toBeVisible();
  await page.getByRole("button", { name: "加载更多 Runs", exact: true }).click();
  await page.getByRole("button", { name: "加载更多", exact: true }).click();
  await expect(page.getByText("item-two", { exact: true })).toBeVisible();
  await expect(page.getByRole("button", { name: /Dry Run.*fixture-b/ })).toBeVisible();
  headUpdated = true;
  await expect(page.getByText("item-one-refreshed", { exact: true })).toBeVisible();
  await expect(page.getByText("item-two", { exact: true })).toBeVisible();
  await expect(page.getByRole("button", { name: /Dry Run.*fixture-b/ })).toBeVisible();
  await page.getByLabel("执行状态").selectOption("FAILED");
  await expect(page.getByText("item-two", { exact: true })).toBeVisible();
  await expect(page.getByText("item-one-refreshed", { exact: true })).toHaveCount(0);
  await page.getByLabel("执行状态").selectOption("");
  late = true;
  const before = firstItems;
  await expect.poll(() => firstItems).toBeGreaterThan(before);
  await page.getByRole("button", { name: /Dry Run.*fixture-b/ }).click();
  await expect(page.getByText("new-selected-item", { exact: true })).toBeVisible();
  await page.waitForTimeout(1_300);
  await expect(page.getByText("late-old-item", { exact: true })).toHaveCount(0);
  await expect(page.getByText("new-selected-item", { exact: true })).toBeVisible();
  await expect(page.locator(".run-detail-heading")).toContainText("fixture-b");
});

test("run commands are single-flight and uncertain command replay uses the same key", async ({ page }) => {
  const keys: string[] = [];
  await setup(page, async (route, url) => {
    if (url.pathname.endsWith("/runs")) { await route.fulfill({ json: pageOf([run("fixture-control", "RUNNING")]) }); return true; }
    if (url.pathname.endsWith("/events")) { await route.fulfill({ contentType: "text/event-stream", body: "" }); return true; }
    if (url.pathname.endsWith("/commands/pause")) {
      keys.push(route.request().headers()["idempotency-key"]);
      await new Promise(resolve => setTimeout(resolve, 400));
      await route.fulfill({ status: 503, json: { message: "response lost" } }); return true;
    }
    return false;
  });
  const pause = page.getByRole("button", { name: "暂停", exact: true });
  await expect(pause).toBeEnabled();
  await pause.evaluate((button: HTMLButtonElement) => { button.click(); button.click(); });
  await expect.poll(() => keys.length).toBe(1);
  await expect(pause).toBeDisabled();
  await expect(pause).toBeEnabled();
  await pause.click();
  await expect.poll(() => keys.length).toBe(2);
  expect(keys[0]).toBeTruthy();
  expect(keys[1]).toBe(keys[0]);
});

test("persisted terminal event closes stream without waiting for a stale run snapshot", async ({ page }) => {
  let streams = 0;
  await setup(page, async (route, url) => {
    if (url.pathname.endsWith("/runs")) { await route.fulfill({ json: pageOf([run("fixture-finalized", "RUNNING")]) }); return true; }
    if (url.pathname.endsWith("/events")) {
      streams++;
      await route.fulfill({ contentType: "text/event-stream", body: "id: 5\nevent: RUN_FINALIZED\ndata: {}\n\n" }); return true;
    }
    return false;
  });
  await expect(page.locator(".event-timeline")).toContainText("RUN_FINALIZED");
  await page.waitForTimeout(1_600);
  expect(streams).toBe(1);
});

test("Dry Run cannot call the legacy potentially live retry endpoint", async ({ page }) => {
  const writes: string[] = [];
  await setup(page, async (route, url) => {
    if (route.request().method() === "POST") writes.push(url.pathname);
    if (url.pathname.endsWith("/runs")) { await route.fulfill({ json: pageOf([run("fixture-dry-failed", "FAILED")]) }); return true; }
    if (url.pathname.endsWith("/events")) { await route.fulfill({ contentType: "text/event-stream", body: "" }); return true; }
    return false;
  });
  await expect(page.locator(".run-detail-heading")).toContainText("DRY RUN");
  await expect(page.getByText(/请从任务重新发起 Dry Run/)).toBeVisible();
  await expect(page.getByRole("button", { name: "重发失败或未发送项" })).toHaveCount(0);
  expect(writes).toEqual([]);
});

test("VIEWER run controls cannot issue a write", async ({ page }) => {
  const writes: string[] = [];
  await setup(page, async (route, url) => {
    if (route.request().method() === "POST") writes.push(url.pathname);
    if (url.pathname.endsWith("/runs")) { await route.fulfill({ json: pageOf([run("viewer-active", "RUNNING"), run("viewer-final", "SUCCEEDED")]) }); return true; }
    if (url.pathname.endsWith("/events")) { await route.fulfill({ contentType: "text/event-stream", body: "" }); return true; }
    return false;
  }, "VIEWER");
  await expect(page.getByRole("button", { name: /发起运行/ })).toBeDisabled();
  await expect(page.getByRole("button", { name: "暂停", exact: true })).toBeDisabled();
  await expect(page.getByRole("button", { name: "取消运行" })).toBeDisabled();
  await expect(page.getByRole("button", { name: "应用", exact: true })).toBeDisabled();
  await page.getByRole("button", { name: /Dry Run.*viewer-final/ }).click();
  await expect(page.getByRole("button", { name: "导出 CSV" })).toBeDisabled();
  expect(writes).toEqual([]);
});

test("overview selects and pins the exact older run absent from the first page", async ({ page }) => {
  let reads = 0;
  const target = run("older-overview-run", "SUCCEEDED");
  await setup(page, async (route, url) => {
    const path = url.pathname;
    if (path.endsWith("/overview")) {
      await route.fulfill({ json: { activeRuns: 0, totalRuns: 2, succeededRuns: 2, problemRuns: 0, active: [], recent: [target], trend: [] } }); return true;
    }
    if (path.endsWith("/runs")) { await route.fulfill({ json: pageOf([run("first-page-newer", "SUCCEEDED")]) }); return true; }
    if (path.endsWith("/runs/older-overview-run")) { reads++; await route.fulfill({ json: target }); return true; }
    if (path.endsWith("/older-overview-run/items")) { await route.fulfill({ json: pageOf([item(target.id, "older-exact-item")]) }); return true; }
    if (path.endsWith("/events")) { await route.fulfill({ contentType: "text/event-stream", body: "" }); return true; }
    return false;
  }, "OPERATOR", false);
  await page.getByRole("button", { name: "查看运行 older-overview-run older-overview-run", exact: true }).click();
  await expect(page.locator(".run-detail-heading")).toContainText("older-overview-run");
  await expect(page.getByText("older-exact-item", { exact: true })).toBeVisible();
  await expect(page.getByText(/已定位/)).toBeVisible();
  expect(reads).toBeGreaterThan(0);
});
