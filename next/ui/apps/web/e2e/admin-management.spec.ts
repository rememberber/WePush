import { expect, test, type Page, type Route } from "@playwright/test";

const now = "2026-08-28T08:00:00Z";
type Role = "VIEWER" | "OPERATOR" | "ADMIN";
interface Workspace { id: string; name: string; status: string; createdAt: string; version: number; role: Role; }
interface Token { tokenId: string; principalId: string; name: string; role: Role; createdAt: string; expiresAt: string; revokedAt: string | null; lastUsedAt: string | null; }

async function mockAdministrativeService(page: Page, scope: "system" | Role) {
  const systemAdministrator = scope === "system";
  const assigned = { id: "ws_default", name: "Local workspace", status: "ACTIVE", createdAt: now,
    version: 0, role: (systemAdministrator ? "ADMIN" : scope) as Role };
  const workspaces: Workspace[] = systemAdministrator ? [assigned] : [{ ...assigned, id: "ws_scoped", name: "Scoped workspace" }];
  const tokens = new Map<string, Token[]>();
  const writes: Array<{ method: string; path: string; body: unknown }> = [];
  const deniedGlobalReads: string[] = [];
  let nextToken = 0;
  await page.route("**/api/v1/**", async (route: Route) => {
    const request = route.request();
    const path = new URL(request.url()).pathname, method = request.method();
    const send = (body: unknown, status = 200) => route.fulfill({ status, contentType: "application/json",
      body: status === 204 ? undefined : JSON.stringify(body) });
    if (method !== "GET") writes.push({ method, path, body: request.postDataJSON() });
    if (path === "/api/v1/system/info") return send({ product: "WePush Next", mode: systemAdministrator ? "standalone" : "server",
      version: "1.4.0", serverTime: now });
    if (path === "/api/v1/session") return send({ securityEnabled: !systemAdministrator, systemAdministrator,
      principalId: systemAdministrator ? "standalone-local" : "principal_test",
      tokenId: systemAdministrator ? null : "current-token", workspaces });
    if (path === "/api/v1/providers") return send([]);
    if (path === "/api/v1/agents" || path === "/api/v1/workspaces" && method === "GET") {
      if (!systemAdministrator) { deniedGlobalReads.push(path); return send({}, 403); }
      return send(path.endsWith("agents") ? [] : workspaces);
    }
    if (path === "/api/v1/workspaces" && method === "POST") {
      if (!systemAdministrator) return send({}, 403);
      const workspace: Workspace = { id: "ws_new", name: request.postDataJSON().name, status: "ACTIVE",
        createdAt: now, version: 0, role: "ADMIN" };
      workspaces.push(workspace); return send(workspace, 201);
    }
    const [, id, tail] = path.match(/^\/api\/v1\/workspaces\/([^/]+)(.*)$/) ?? [];
    const workspace = workspaces.find((item) => item.id === id);
    if (!workspace) return send({}, 404);
    if (!tail && method === "PATCH") {
      if (workspace.role !== "ADMIN") return send({}, 403);
      const body = request.postDataJSON();
      if (body.version !== workspace.version) return send({}, 409);
      workspace.name = body.name; workspace.version++;
      return send(workspace);
    }
    if (tail === "/overview") return send({ activeRuns: 0, totalRuns: 0, succeededRuns: 0,
      problemRuns: 0, active: [], recent: [], trend: [] });
    if (tail === "/policy") {
      if (workspace.role !== "ADMIN") return send({}, 403);
      return send({ workspaceId: id, version: 0, maxAgents: 0, maxConcurrentRuns: 0, maxTotalConcurrency: 0,
        artifactQuotaBytes: 0, artifactRetentionSeconds: 300, usedAgents: 0, activeRuns: 0, usedConcurrency: 0,
        usedArtifactBytes: 0, updatedAt: now });
    }
    if (tail === "/audit-events") return workspace.role === "ADMIN" ? send({ items: [], page: { hasMore: false } }) : send({}, 403);
    if (tail?.startsWith("/api-tokens")) {
      if (workspace.role !== "ADMIN") return send({}, 403);
      const list = tokens.get(workspace.id) ?? [];
      tokens.set(workspace.id, list);
      if (method === "POST") {
        const body = request.postDataJSON();
        const token = { tokenId: `token_${++nextToken}`, principalId: "principal_issued", name: body.name,
          role: body.role, createdAt: now, expiresAt: "2035-08-28T08:00:00Z", revokedAt: null, lastUsedAt: null };
        list.push(token);
        return send({ ...token, token: "wpu.test-issued-secret", workspaceId: workspace.id }, 201);
      }
      if (method === "DELETE") {
        const token = list.find((item) => tail === `/api-tokens/${item.tokenId}`);
        if (!token) return send({}, 404);
        token.revokedAt = now;
        return send(null, 204);
      }
      return send(list);
    }
    return send({ items: [], page: { hasMore: false } });
  });
  return { workspaces, writes, deniedGlobalReads, tokens };
}

test("system administrator creates, switches, renames and manages a Workspace Token", async ({ page }) => {
  const state = await mockAdministrativeService(page, "system");
  await page.goto("/");
  await expect(page.getByText("Service 已连接")).toBeVisible();
  await page.getByRole("button", { name: "设置", exact: true }).click();
  await expect(page.getByRole("heading", { name: "Workspace 管理", exact: true })).toBeVisible();
  await page.getByLabel("新 Workspace 名称").fill("QA workspace");
  await page.getByRole("button", { name: "创建 Workspace", exact: true }).click();
  await expect(page.getByRole("combobox", { name: "选择 Workspace" })).toHaveValue("ws_new");
  await page.getByRole("button", { name: "重命名 Workspace QA workspace" }).click();
  await page.getByLabel("Workspace 新名称").fill("Renamed QA");
  await page.getByRole("button", { name: "保存名称", exact: true }).click();
  await expect(page.getByRole("button", { name: "重命名 Workspace Renamed QA" })).toBeVisible();

  await page.getByLabel("令牌名称").fill("qa-readonly");
  await page.getByLabel("令牌角色").selectOption("VIEWER");
  await page.getByLabel("有效期（天）").fill("7");
  await page.getByRole("button", { name: "签发 API Token", exact: true }).click();
  await expect(page.getByLabel("新签发的 API Token")).toHaveText("wpu.test-issued-secret");
  expect(await page.evaluate(() => JSON.stringify({ ...localStorage, ...sessionStorage }))).not.toContain("wpu.test-issued-secret");
  await page.getByRole("button", { name: "关闭明文" }).click();
  await expect(page.getByText("wpu.test-issued-secret")).toHaveCount(0);
  await page.getByRole("button", { name: "撤销令牌 qa-readonly" }).click();
  await expect(page.getByRole("group", { name: "确认撤销令牌 qa-readonly" })).toBeVisible();
  await page.getByRole("button", { name: "确认撤销", exact: true }).click();
  await expect(page.getByText("已撤销", { exact: true })).toBeVisible();
  expect(state.writes).toContainEqual({ method: "POST", path: "/api/v1/workspaces/ws_new/api-tokens",
    body: { name: "qa-readonly", role: "VIEWER", ttl: "P7D" } });
  expect(state.writes).toContainEqual({ method: "PATCH", path: "/api/v1/workspaces/ws_new", body: { name: "Renamed QA", version: 0 } });
  await page.getByRole("button", { name: "切换到 Workspace Local workspace" }).click();
  await expect(page.getByRole("combobox", { name: "选择 Workspace" })).toHaveValue("ws_default");
  await expect(page.getByText("qa-readonly", { exact: true })).toHaveCount(0);
});

for (const role of ["VIEWER", "OPERATOR", "ADMIN"] as const) {
  test(`scoped ${role} connects without querying global administration and only exposes authorized controls`, async ({ page }) => {
    const state = await mockAdministrativeService(page, role);
    await page.goto("/");
    await expect(page.getByText("Service 已连接")).toBeVisible();
    await page.getByRole("button", { name: "设置", exact: true }).click();
    await expect(page.getByRole("heading", { name: "Workspace 管理", exact: true })).toBeVisible();
    await expect(page.getByRole("button", { name: "创建 Workspace", exact: true })).toHaveCount(0);
    await expect(page.getByRole("button", { name: "Agents", exact: true })).toHaveCount(0);
    if (role === "ADMIN") {
      await expect(page.getByRole("button", { name: "签发 API Token", exact: true })).toBeVisible();
      await page.getByRole("button", { name: "重命名 Workspace Scoped workspace" }).click();
      await page.getByLabel("Workspace 新名称").fill("Scoped renamed");
      await page.getByRole("button", { name: "保存名称", exact: true }).click();
      await expect(page.getByRole("button", { name: "重命名 Workspace Scoped renamed" })).toBeVisible();
    } else {
      await expect(page.getByRole("button", { name: "签发 API Token", exact: true })).toHaveCount(0);
      await expect(page.getByRole("button", { name: "重命名 Workspace Scoped workspace" })).toHaveCount(0);
      await expect(page.getByRole("heading", { name: "Workspace 资源治理", exact: true })).toHaveCount(0);
    }
    expect(state.deniedGlobalReads).toEqual([]);
  });
}
