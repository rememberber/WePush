import { expect, test, type Page } from "@playwright/test";

const workspaceId = "ws_default";
const timestamp = "2026-12-26T00:00:00Z";
const common = { workspaceId, createdAt: timestamp, updatedAt: timestamp, version: 1, status: "ACTIVE" };
const provider = { providerId: "smtp", displayName: "SMTP 邮件", implementationVersion: "1.0.0", capabilities: ["dry_run"], maximumConcurrency: 16,
  links: { accountSchema: "/api/v1/schemas/account", messageSchema: "/api/v1/schemas/message", recipientSchema: "/api/v1/schemas/recipient" } };

async function fixture(page: Page, dryPass = true, twoWorkspaces = false, beforeRecipientSchema?: () => Promise<void>) {
  const schedules: Record<string, unknown>[] = [];
  const accounts: Record<string, unknown>[] = [], messages: Record<string, unknown>[] = [], audiences: Record<string, unknown>[] = [], jobs: Record<string, unknown>[] = [];
  const calls: Array<{ path: string; body: Record<string, unknown>; key?: string }> = [];
  let polls = 0;
  let rejectFirstLive = false;
  let loseAccountResponse = false;
  await page.route("**/api/v1/**", async (route) => {
    const request = route.request(); const path = new URL(request.url()).pathname;
    const method = request.method();
    const body: Record<string, unknown> = method === "POST" ? request.postDataJSON() : {};
    if (method === "POST") calls.push({ path, body, key: request.headers()["idempotency-key"] });
    const pageOf = (items: unknown[]) => ({ items, page: { hasMore: false } });
    let response: unknown;
    if (path.endsWith("/session")) { await route.fulfill({ status: 404, json: { message: "legacy service" } }); return; }
    if (path.endsWith("/system/info")) response = { product: "WePush Next", version: "1.4.0", mode: "standalone", serverTime: timestamp };
    else if (path.endsWith("/providers")) response = [provider];
    else if (path.endsWith("/agents")) response = [];
    else if (path.endsWith("/workspaces")) response = [{ id: workspaceId, name: "Local workspace", status: "ACTIVE", createdAt: timestamp, version: 1 }, ...(twoWorkspaces ? [{ id: "ws_other", name: "Second workspace", status: "ACTIVE", createdAt: timestamp, version: 1 }] : [])];
    else if (path.endsWith("/overview")) response = { activeRuns: 0, totalRuns: 0, succeededRuns: 0, problemRuns: 0, active: [], recent: [], trend: [] };
    else if (path.endsWith("/schemas/account")) response = { type: "object", properties: { host: { type: "string", title: "服务器", default: "localhost" } }, required: ["host"] };
    else if (path.endsWith("/schemas/message")) response = { type: "object", properties: { subject: { type: "string", title: "主题", default: "测试消息" } }, required: ["subject"] };
    else if (path.endsWith("/schemas/recipient")) { await beforeRecipientSchema?.(); response = { type: "object", properties: { email: { type: "string", format: "email" }, name: { type: "string" } }, required: ["email"], additionalProperties: true }; }
    else if (path.endsWith("/accounts")) {
      if (method === "POST") { response = { ...common, ...body, id: "account_test" }; accounts.push(response as Record<string, unknown>); if (loseAccountResponse) { loseAccountResponse = false; await route.abort("failed"); return; } }
      else response = pageOf(accounts);
    } else if (path.endsWith("/messages")) {
      if (method === "POST") { response = { ...common, ...body, id: "message_test", revision: 1, schemaVersion: "1", contentHash: "abc" }; messages.push(response as Record<string, unknown>); }
      else response = pageOf(messages);
    } else if (path.endsWith("/audiences")) {
      if (method === "POST") { response = { ...common, name: body.name, id: "audience_test", revision: 1, recordCount: (body.recipients as unknown[]).length, snapshotId: "snap-1", contentHash: "def" }; audiences.push(response as Record<string, unknown>); }
      else response = pageOf(audiences);
    } else if (path.endsWith("/jobs")) {
      if (method === "POST") { response = { ...common, ...body, id: "job_test", archived: false, policies: {} }; jobs.push(response as Record<string, unknown>); }
      else response = pageOf(jobs);
    } else if (path.endsWith("/schedules")) {
      if (method === "POST") { response = { ...common, ...body, id: "schedule_test", nextFireAt: "2026-12-28T01:00:00Z" }; schedules.push(response as Record<string, unknown>); }
      else response = pageOf(schedules);
    } else if (path.endsWith("/run-confirmation")) {
      response = { jobId: "job_test", jobName: jobs[0]?.name, providerId: "smtp", providerVersion: "1.0.0", accountId: "account_test", accountName: accounts[0]?.name, audienceId: "audience_test", audienceName: audiences[0]?.name, audienceCount: 2, targetConcurrency: 1, rateLimitPermits: 1, rateLimitPeriod: "PT1S", policies: {}, estimatedItems: 2, expiresAt: new Date(Date.now() + 300_000).toISOString(), confirmationToken: "test-only-token" };
    } else if (path.endsWith("/runs") && method === "POST") {
      // Intercept every run POST locally; no external provider or Service receives a real send.
      if (!body.dryRun && rejectFirstLive) { rejectFirstLive = false; await route.abort("failed"); return; }
      await new Promise((resolve) => setTimeout(resolve, 100));
      response = { ...common, id: body.dryRun ? "dry_test" : "live_test", jobId: "job_test", jobName: jobs[0]?.name, dryRun: body.dryRun, state: "PENDING", counters: { total: 2, succeeded: 0, failed: 0, unknown: 0, unsent: 0, skipped: 0, retried: 0 }, links: {} };
    } else if (path.endsWith("/runs/dry_test")) {
      polls++;
      response = { ...common, id: "dry_test", jobId: "job_test", jobName: jobs[0]?.name, dryRun: true, state: polls < 2 ? "RUNNING" : dryPass ? "SUCCEEDED" : "PARTIAL", counters: { total: 2, succeeded: polls < 2 ? 1 : dryPass ? 2 : 1, failed: polls < 2 || dryPass ? 0 : 1, unknown: 0, unsent: 0, skipped: 0, retried: 0 }, links: {} };
    } else response = pageOf([]);
    await route.fulfill({ json: response });
  });
  return { calls, accounts, messages, audiences, jobs, schedules, failNextLiveResponse: () => { rejectFirstLive = true; }, loseNextAccountResponse: () => { loseAccountResponse = true; } };
}

async function fillWizard(page: Page) {
  await page.goto("/");
  await expect(page.getByText("Service 已连接")).toBeVisible();
  await page.getByRole("navigation", { name: "主导航" }).getByRole("button", { name: "新建推送", exact: true }).click();
  await page.getByLabel("推送名称").fill("向导隔离测试");
  await page.getByRole("button", { name: /SMTP 邮件/ }).click();
  await page.getByRole("button", { name: "下一步", exact: true }).click();
  await expect(page.getByLabel("账号名称")).toBeVisible();
  await page.getByLabel("账号名称").fill("临时邮箱账号");
  await page.getByRole("button", { name: "保存账号并继续" }).click();
  await expect(page.getByLabel("消息名称")).toBeVisible();
  await page.getByLabel("消息名称").fill("临时测试消息");
  await page.getByRole("button", { name: "保存消息并继续" }).click();
  await expect(page.getByLabel("受众名称")).toBeVisible();
  await page.getByLabel("受众名称").fill("临时名单");
  const list = page.getByLabel("粘贴受众列表");
  await list.fill("bad-email");
  await expect(page.getByRole("alert")).toContainText("邮箱格式无效");
  await expect(page.getByRole("button", { name: "保存受众并继续" })).toBeDisabled();
  await page.getByLabel("名单列名").fill("email, name");
  await list.fill("one@example.invalid\t甲\none@example.invalid\t乙");
  await expect(page.getByRole("alert")).toContainText("标识重复");
  await list.fill("one@example.invalid\t甲\ntwo@example.invalid\t乙");
  await page.getByRole("button", { name: "保存受众并继续" }).click();
  await expect(page.getByRole("heading", { name: "模拟测试", exact: true })).toBeVisible();
  const start = page.getByRole("button", { name: "开始模拟测试（Dry Run）" });
  // Model two rapid events within one React render; the synchronous action lock must reject the second.
  await start.evaluate((button: HTMLButtonElement) => { button.click(); button.click(); });
}

test("guided push creates scoped resources, polls Dry Run, requires explicit confirmation, uses stable send idempotency", async ({ page }) => {
  const mock = await fixture(page);
  await fillWizard(page);
  await expect(page.getByText("模拟测试通过", { exact: true })).toBeVisible();
  const audience = mock.calls.find((call) => call.path.endsWith("/audiences"));
  expect(audience?.body.recipients).toEqual([{ itemId: "one@example.invalid", fields: { email: "one@example.invalid", name: "甲" } }, { itemId: "two@example.invalid", fields: { email: "two@example.invalid", name: "乙" } }]);
  const runs = () => mock.calls.filter((call) => call.path.endsWith("/runs"));
  expect(runs()).toHaveLength(1);
  expect(runs()[0]?.body.dryRun).toBe(true);
  await page.getByRole("button", { name: "进入正式发送确认" }).click();
  const send = page.getByRole("button", { name: "确认并正式发送" });
  await expect(send).toBeDisabled();
  await expect(page.getByText("这一步将真正发送消息", { exact: true })).toBeVisible();
  expect(runs()).toHaveLength(1);
  await page.getByRole("button", { name: "取消正式发送" }).click();
  // No business data is unsaved after a terminal dry run and a cancelled live
  // confirmation. A real native close must not show an unload dialog.
  await expect.poll(() => page.evaluate(() => {
    const event = new Event("beforeunload", { cancelable: true });
    window.dispatchEvent(event);
    return event.defaultPrevented;
  })).toBe(false);
  expect(runs()).toHaveLength(1);
  await page.getByRole("button", { name: "进入正式发送确认" }).click();
  await page.getByLabel("我已核对消息内容和实际收件人，确认发出真实消息。").check();
  await expect(send).toBeEnabled();
  mock.failNextLiveResponse();
  await send.click();
  await expect(page.getByRole("alert")).toContainText("发送结果可能未返回");
  const retry = page.getByRole("button", { name: "按原幂等键重试提交" });
  await retry.evaluate((button: HTMLButtonElement) => { button.click(); button.click(); });
  await expect(page.locator(".wizard-card").getByText(/正式运行已创建，当前状态/)).toBeVisible();
  expect(runs()).toHaveLength(3);
  expect(runs()[1]?.body).toEqual({ dryRun: false, reason: "push-wizard-live", confirmationToken: "test-only-token" });
  expect(runs()[2]?.body).toEqual(runs()[1]?.body);
  expect(runs()[2]?.key).toBe(runs()[1]?.key);
  expect(runs()[2]?.key).not.toBe(runs()[0]?.key);
  await expect(page.getByRole("button", { name: "确认并正式发送" })).toHaveCount(0);
});

test("failed Dry Run cannot open a live confirmation or send", async ({ page }) => {
  const mock = await fixture(page, false);
  await fillWizard(page);
  await expect(page.getByText("模拟测试未通过", { exact: true })).toBeVisible();
  await expect(page.getByRole("button", { name: "进入正式发送确认" })).toHaveCount(0);
  await expect(page.getByRole("button", { name: "确认并正式发送" })).toHaveCount(0);
  expect(mock.calls.filter((call) => call.path.endsWith("/runs")).map((call) => call.body.dryRun)).toEqual([true]);
  expect(mock.calls.filter((call) => call.path.endsWith("/run-confirmation"))).toHaveLength(0);
});

test("wizard refuses live send after a resource revision changes between test and confirmation", async ({ page }) => {
  const mock = await fixture(page);
  await fillWizard(page);
  await expect(page.getByText("模拟测试通过", { exact: true })).toBeVisible();
  mock.messages[0]!.version = 2;
  await page.getByRole("button", { name: "进入正式发送确认" }).click();
  await expect(page.getByRole("alert")).toContainText("资源在模拟测试后发生变化");
  await expect(page.getByRole("button", { name: "确认并正式发送" })).toHaveCount(0);
  expect(mock.calls.filter((call) => call.path.endsWith("/runs")).map((call) => call.body.dryRun)).toEqual([true]);
});


test("an account save with a lost response reloads the resource instead of creating a duplicate", async ({ page }) => {
  const mock = await fixture(page);
  await page.goto("/");
  await expect(page.getByText("Service 已连接")).toBeVisible();
  await page.getByRole("navigation", { name: "主导航" }).getByRole("button", { name: "新建推送", exact: true }).click();
  await page.getByRole("button", { name: /SMTP 邮件/ }).click();
  await page.getByRole("button", { name: "下一步", exact: true }).click();
  await expect(page.getByLabel("账号名称")).toBeVisible();
  await page.getByLabel("账号名称").fill("丢失响应但已保存账号");
  mock.loseNextAccountResponse();
  const save = page.getByRole("button", { name: "保存账号并继续" });
  await save.click();
  await expect(page.getByText("上次保存结果未确认")).toBeVisible();
  await expect(save).toBeDisabled();
  await page.getByRole("button", { name: "重新读取资源" }).click();
  await page.getByLabel("渠道账号").selectOption({ label: "丢失响应但已保存账号" });
  await page.getByRole("button", { name: "下一步", exact: true }).click();
  await expect(page.getByLabel("消息名称")).toBeVisible();
  expect(mock.calls.filter((call) => call.path.endsWith("/accounts"))).toHaveLength(1);
});

test("CSV file maps source columns, shows sample variable substitution and saves exactly validated recipients", async ({ page }) => {
  let releaseSchema!: () => void;
  let schemaRequested!: () => void;
  const schemaGate = new Promise<void>(resolve => { releaseSchema = resolve; });
  const schemaStarted = new Promise<void>(resolve => { schemaRequested = resolve; });
  const mock = await fixture(page, true, false, async () => { schemaRequested(); await schemaGate; });
  await page.goto("/");
  await expect(page.getByText("Service 已连接")).toBeVisible();
  await page.getByRole("navigation", {name:"主导航"}).getByRole("button", {name:"新建推送", exact:true}).click();
  await page.getByRole("button", {name:/SMTP 邮件/}).click();
  await page.getByRole("button",{name:"下一步",exact:true}).click();
  await page.getByRole("button",{name:"保存账号并继续"}).click();
  await page.locator("#schema-field-subject").fill("你好 {{name}}");
  await page.getByText("模板变量预览 · 1 个").click();
  await page.getByLabel("示例变量 name").fill("示例用户");
  await expect(page.locator(".template-preview pre")).toContainText("你好 示例用户");
  await page.getByRole("button",{name:"保存消息并继续"}).click();
  const csvInput = page.getByLabel("导入 CSV / TSV / TXT 文件");
  await schemaStarted;
  try { await expect(csvInput).toHaveCount(0); } finally { releaseSchema(); }
  await expect(csvInput).toBeEnabled();
  await csvInput.setInputFiles({name:"fixture.csv",mimeType:"text/csv",buffer:Buffer.from('Email,Title\r\n"one@example.invalid","甲,同学"\r\n"two@example.invalid","乙"')});
  await expect(page.getByLabel("名单列名")).toHaveValue("Email, Title");
  await page.getByLabel("名单列名").fill("email, name");
  await expect(page.getByText("有效名单")).toContainText("2");
  await page.getByText("预览前 5 条（数据只在本地显示）").click();
  await expect(page.locator(".wizard-preview-table")).toContainText("甲,同学");
  await page.getByRole("button",{name:"保存受众并继续"}).click();
  await expect(page.getByRole("heading",{name:"模拟测试",exact:true})).toBeVisible();
  expect(mock.calls.find(call => call.path.endsWith("/audiences"))?.body.recipients).toEqual([{itemId:"one@example.invalid",fields:{email:"one@example.invalid",name:"甲,同学"}},{itemId:"two@example.invalid",fields:{email:"two@example.invalid",name:"乙"}}]);
  expect(mock.calls.filter(call=>call.path.endsWith("/runs"))).toHaveLength(0);
});

test("schedule preview uses explicit timezone and creation does not enable real delivery", async ({page})=>{
  const mock = await fixture(page);
  mock.jobs.push({...common,id:"job_schedule",name:"Synthetic job",enabled:true,policies:{},accountId:"a",messageId:"m",audienceId:"r"});
  await page.goto("/");
  await expect(page.getByText("Service 已连接")).toBeVisible();
  await page.getByRole("navigation",{name:"主导航"}).getByRole("button",{name:"任务与调度", exact:true}).click();
  await page.getByLabel("调度时区").fill("not/a-zone");
  await expect(page.getByRole("button",{name:"创建停用调度"})).toBeDisabled();
  await page.getByLabel("调度时区").fill("Asia/Shanghai");
  await expect(page.locator(".schedule-preview")).toContainText("Asia/Shanghai");
  await expect(page.locator(".schedule-preview")).toContainText("09:00:00");
  await page.getByRole("button",{name:"创建停用调度"}).click();
  await expect(page.getByText("参考时间（停用）", {exact:false})).toBeVisible();
  expect(mock.calls.find(call => call.path.endsWith("/schedules"))?.body).toMatchObject({jobId:"job_schedule",timezone:"Asia/Shanghai",enabled:false,misfirePolicy:"SKIP"});
  expect(mock.calls.filter(call=>call.path.endsWith("/runs"))).toHaveLength(0);
});


test("wizard resumes an in-memory draft across navigation and clears it only after an explicit workspace switch", async ({ page }) => {
  const mock = await fixture(page, true, true);
  await page.goto("/");
  await expect(page.locator(".connection-pill")).toHaveAttribute("aria-label", "Service 已连接");
  const nav = page.getByRole("navigation", { name: "主导航" });
  const start = nav.getByRole("button", { name: "新建推送", exact: true });
  await start.click();
  await page.getByRole("button", { name: /SMTP 邮件/ }).click();
  await page.getByRole("button", { name: "下一步", exact: true }).click();
  await page.getByLabel("账号名称").fill("synthetic-draft-only");
  await expect.poll(() => page.evaluate(() => {
    const event = new Event("beforeunload", { cancelable: true });
    window.dispatchEvent(event);
    return event.defaultPrevented;
  })).toBe(true);
  await nav.getByRole("button", { name: "总览", exact: true }).click();
  await start.click();
  await expect(page.getByLabel("账号名称")).toHaveValue("synthetic-draft-only");
  const picker = page.getByRole("combobox", { name: "选择 Workspace" });
  page.once("dialog", dialog => dialog.dismiss());
  await picker.selectOption("ws_other");
  await expect(picker).toHaveValue("ws_default");
  await expect(page.getByLabel("账号名称")).toHaveValue("synthetic-draft-only");
  page.once("dialog", dialog => dialog.accept());
  await picker.selectOption("ws_other");
  await expect(page.locator(".connection-pill")).toHaveAttribute("aria-label", "Service 已连接");
  await expect(picker).toHaveValue("ws_other");
  await expect(page.getByLabel("账号名称")).toHaveCount(0);
  expect(await page.evaluate(() => JSON.stringify({ ...localStorage, ...sessionStorage }))).not.toContain("synthetic-draft-only");
  expect(mock.calls).toHaveLength(0);
});
