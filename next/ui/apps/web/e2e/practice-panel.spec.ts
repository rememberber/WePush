import { expect, test } from "@playwright/test";

test("one-click scenario explicitly creates synthetic resources and submits exactly one dry run", async ({ page }) => {
  const calls: Array<{ path: string; body: Record<string, unknown> }> = [];
  const stamp = "2026-12-26T00:00:00Z";
  await page.route("**/api/v1/**", async (route) => {
    const path = new URL(route.request().url()).pathname;
    const method = route.request().method();
    const ws = { id: "ws_default", name: "Local", status: "ACTIVE", createdAt: stamp, version: 1, role: "OPERATOR" };
    const run = { id: "demo-run", state: "SUCCEEDED", dryRun: true, counters: { total: 2, succeeded: 2, failed: 0, unknown: 0, unsent: 0, skipped: 0, retried: 0 }, links: {} };
    let result: unknown = { items: [], page: { hasMore: false } };
    if (path.endsWith("/system/info")) result = { product: "WePush Next", version: "1.5.0", mode: "standalone", serverTime: stamp };
    else if (path.endsWith("/session")) result = { principalId: "test", tokenId: null, systemAdministrator: false, securityEnabled: true, workspaces: [ws] };
    else if (path.endsWith("/providers")) result = [{ providerId: "wepush.http", displayName: "HTTP", implementationVersion: "0.1.0", capabilities: ["DRY_RUN"], maximumConcurrency: 1, links: {} }];
    else if (path.endsWith("/overview")) result = { activeRuns: 0, totalRuns: 0, succeededRuns: 0, problemRuns: 0, active: [], recent: [], trend: [] };
    else if (method === "POST") {
      const body = route.request().postDataJSON();
      calls.push({ path, body });
      result = path.endsWith("/runs") ? run : { id: path.split("/").at(-1) + "-demo", ...body };
    }
    await route.fulfill({ json: result });
  });
  await page.goto("/");
  const panel = page.getByRole("region", { name: "三分钟安全演练" });
  const create = panel.getByRole("button", { name: "创建示例并仅演练" });
  await expect(create).toBeEnabled();
  expect(calls).toHaveLength(0);
  await panel.getByLabel("选择示例场景").selectOption("order");
  await panel.getByText("预览示例消息与合成受众").click();
  await expect(panel.getByText(/DEMO-001/)).toBeVisible();
  await create.evaluate((button: HTMLButtonElement) => { button.click(); button.click(); });
  await expect(panel.getByText("安全演练通过")).toBeVisible();
  await expect(create).toBeDisabled();
  expect(calls).toHaveLength(5);
  expect(calls[0]?.body.configuration).toMatchObject({ baseUrl: "https://example.invalid", allowPrivateAddresses: false, auth: { type: "NONE" } });
  expect(calls[2]?.body.recipients).toEqual([{ itemId: "demo-order-1", fields: { order: "DEMO-001", state: "已完成" } }, { itemId: "demo-order-2", fields: { order: "DEMO-002", state: "待处理" } }]);
  expect(calls[4]?.body).toEqual({ dryRun: true, reason: "quickstart-demo" });
  expect(calls.every((item) => item.path.includes("/workspaces/ws_default/"))).toBeTruthy();
});

test("viewer cannot create demo resources", async ({ page }) => {
  let writes = 0;
  await page.route("**/api/v1/**", async (route) => {
    const path = new URL(route.request().url()).pathname;
    if (route.request().method() !== "GET") writes++;
    let result: unknown = { items: [], page: { hasMore: false } };
    if (path.endsWith("/system/info")) result = { product: "WePush Next", version: "1.5.0", mode: "standalone", serverTime: "2026-12-26T00:00:00Z" };
    else if (path.endsWith("/session")) result = { principalId: "viewer", tokenId: null, systemAdministrator: false, securityEnabled: true, workspaces: [{ id: "ws_default", name: "Local", role: "VIEWER" }] };
    else if (path.endsWith("/providers")) result = [{ providerId: "wepush.http", displayName: "HTTP", implementationVersion: "0.1.0", capabilities: ["dry_run"], links: {} }];
    else if (path.endsWith("/overview")) result = { activeRuns: 0, totalRuns: 0, succeededRuns: 0, problemRuns: 0, active: [], recent: [], trend: [] };
    await route.fulfill({ json: result });
  });
  await page.goto("/");
  const panel = page.getByRole("region", { name: "三分钟安全演练" });
  await expect(panel.getByText("需要 Workspace 操作员或管理员权限。")).toBeVisible();
  await expect(panel.getByRole("button", { name: "创建示例并仅演练" })).toBeDisabled();
  expect(writes).toBe(0);
});
