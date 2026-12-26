// Runs only against a new temporary Service/database and a local HTTP fixture.
import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import { createServer } from "node:http";
import { randomUUID, createHash } from "node:crypto";
import { mkdtemp, rm, stat, realpath } from "node:fs/promises";
import { tmpdir } from "node:os";
import { resolve, join } from "node:path";
import { setTimeout as delay } from "node:timers/promises";
import { Client } from "@modelcontextprotocol/sdk/client/index.js";
import { StdioClientTransport } from "@modelcontextprotocol/sdk/client/stdio.js";

const root = await mkdtemp(join(tmpdir(), "wepush-ai-service-"));
const token = randomUUID() + randomUUID();
let delivered = 0;
const provider = createServer((_request, response) => { delivered++; response.end("{}"); });
await new Promise((done) => provider.listen(0, "127.0.0.1", done));
const portReservation = createServer();
await new Promise((done) => portReservation.listen(0, "127.0.0.1", done));
const port = portReservation.address().port;
await new Promise((done) => portReservation.close(done));
const url = `http://127.0.0.1:${port}`;
// Strip inherited Spring/Service/JVM injection and force all writes into the
// disposable profile. No inherited external database, S3 or remote Agent.
const env = Object.fromEntries(Object.entries(process.env).filter(([key]) =>
  !/^(WEPUSH_|SPRING_|SERVER_|MANAGEMENT_|LOADER_|LOGGING_|JAVA_TOOL_OPTIONS$|JDK_JAVA_OPTIONS$|_JAVA_OPTIONS$|JAVA_OPTIONS$|JAVA_OPTS$|JVM_OPTS$|CLASSPATH$)/i.test(key)));
const database = join(root, "fixture.db");
const masterKey = join(root, "secrets", "master-key.json");
const service = spawn("java", ["-jar", resolve("../../../service/service-app/target/wepush-next-service.jar"),
  "--spring.config.location=classpath:/application.yaml", "--server.shutdown=immediate"], {
  cwd: root, env: { ...env, WEPUSH_MODE: "standalone", WEPUSH_EXECUTION_MODE: "embedded",
    WEPUSH_BIND_ADDRESS: "127.0.0.1", WEPUSH_PORT: String(port), WEPUSH_AGENT_GRPC_ADDRESS: "127.0.0.1",
    WEPUSH_AGENT_GRPC_PORT: "0", WEPUSH_AGENT_PUBLIC_BASE_URL: url,
    WEPUSH_DATABASE_KIND: "sqlite", WEPUSH_DATABASE_PATH: database,
    WEPUSH_ARTIFACT_KIND: "local", WEPUSH_ARTIFACT_ROOT: join(root, "artifacts"), WEPUSH_MASTER_KEY_PATH: masterKey,
    WEPUSH_AGENT_CA_KEY_PATH: join(root, "agent-ca", "ca-key.pem"),
    WEPUSH_AGENT_CA_CERTIFICATE_PATH: join(root, "agent-ca", "ca-certificate.pem"),
    WEPUSH_SECURITY_ENABLED: "true", WEPUSH_BOOTSTRAP_TOKEN: token },
  stdio: ["ignore", "pipe", "pipe"],
});
const exited = new Promise((done) => service.once("close", done));
let logs = "";
service.stdout.on("data", (data) => { logs = (logs + data).slice(-20000); });
service.stderr.on("data", (data) => { logs = (logs + data).slice(-20000); });
service.on("error", (error) => { logs += error.message; });
const client = new Client({ name: "wepush-service-smoke", version: "1" });
try {
  let ready = false;
  for (let attempt = 0; attempt < 60; attempt++) {
    if (service.exitCode !== null) throw new Error(`Service exited: ${logs}`);
    try { ready = (await fetch(`${url}/actuator/health`, { signal: AbortSignal.timeout(1000) })).ok; } catch { /* wait for startup */ }
    if (ready) break;
    await delay(500);
  }
  assert.ok(ready, `Service not ready: ${logs}`);
  // Port reservation cannot be held by the child during bind. Prove this is
  // our private Service (fresh on-disk profile and unique bootstrap token,
  // with authentication enabled) before making any POST, even Dry Run.
  assert.equal(service.exitCode, null, "Fixture Service must still be running");
  const profile = await realpath(root);
  assert.equal(await realpath(database), join(profile, "fixture.db"));
  assert.ok((await stat(database)).isFile());
  assert.equal(await realpath(masterKey), join(profile, "secrets", "master-key.json"));
  assert.ok((await stat(masterKey)).isFile());
  const probe = (credential) => fetch(`${url}/api/v1/session`, { redirect: "error",
    headers: credential ? { Authorization: `Bearer ${credential}` } : {}, signal: AbortSignal.timeout(3000) });
  assert.equal((await probe()).status, 401, "Fixture Service must deny anonymous access");
  assert.equal((await probe(randomUUID())).status, 401, "Fixture Service must deny unknown token");
  const authenticated = await probe(token);
  assert.equal(authenticated.status, 200, "Fixture must recognize only its own bootstrap credential");
  const fixtureIdentity = await authenticated.json();
  assert.equal(fixtureIdentity.securityEnabled, true);
  assert.equal(fixtureIdentity.systemAdministrator, true);
  assert.equal(fixtureIdentity.workspaces.length, 1);
  assert.equal(fixtureIdentity.workspaces[0].id, "ws_default");
  await client.connect(new StdioClientTransport({ command: process.execPath, args: [resolve("dist/wepush-ai.mjs"), "mcp"],
    env: { WEPUSH_SERVICE_URL: url, WEPUSH_API_TOKEN: token }, stderr: "pipe" }));
  const call = async (name, args = {}) => {
    const result = await client.callTool({ name, arguments: args });
    assert.notEqual(result.isError, true, JSON.stringify(result));
    return JSON.parse(result.content[0].text);
  };
  const adminSession = await call("wepush_session");
  assert.equal(adminSession.role, "ADMIN");
  assert.equal(adminSession.canWrite, true);
  assert.ok(!JSON.stringify(adminSession).includes(token));
  const providers = await call("wepush_list_providers");
  const http = providers.find((item) => item.providerId === "wepush.http");
  assert.ok(http);
  const identity = { providerId: http.providerId, providerVersion: http.implementationVersion };
  assert.equal((await call("wepush_provider_schema", { ...identity, kind: "message" })).type, "object");
  const accountResponse = await fetch(`${url}/api/v1/workspaces/ws_default/accounts`, {
    method: "POST", headers: { Authorization: `Bearer ${token}`, "Content-Type": "application/json" },
    body: JSON.stringify({ ...identity, name: "AI smoke fixture", configuration: {
      baseUrl: `http://127.0.0.1:${provider.address().port}`, allowPrivateAddresses: true, auth: { type: "NONE" },
    } }),
  });
  assert.equal(accountResponse.status, 201);
  const account = await accountResponse.json();
  const message = await call("wepush_create_message", { ...identity, name: "AI smoke", content: { method: "POST", path: "/notify", bodyTemplate: "{{text}}" } });
  const audience = await call("wepush_create_audience", { name: "AI smoke", recipients: [{ itemId: "item_1", fields: { text: "fixture" } }] });
  const job = await call("wepush_create_job", { name: "AI smoke", accountId: account.id, messageId: message.id, audienceId: audience.id });
  const preview = await call("wepush_prepare_run", { jobId: job.id });
  assert.equal(preview.audienceCount, 1);
  assert.ok(preview.confirmationToken);
  assert.equal(preview.message.id, message.id);
  assert.equal(preview.message.content.path, "/notify");
  const invalid = await client.callTool({ name: "wepush_send_run", arguments: {
    jobId: job.id, confirmationToken: preview.confirmationToken, idempotencyKey: randomUUID(), userConfirmed: true,
  } });
  assert.equal(invalid.isError, true);
  const forgedToken = "not-a-valid-service-issued-confirmation";
  const forged = await client.callTool({ name: "wepush_send_run", arguments: {
    jobId: job.id, confirmationToken: forgedToken,
    idempotencyKey: "ai-confirm-" + createHash("sha256").update(forgedToken).digest("hex"), userConfirmed: true,
  } });
  assert.equal(forged.isError, true, "Service must reject forged confirmation even with a matching client key");
  const key = randomUUID();
  const run = await call("wepush_dry_run", { jobId: job.id, idempotencyKey: key });
  assert.equal((await call("wepush_dry_run", { jobId: job.id, idempotencyKey: key })).id, run.id);
  let state;
  for (let attempt = 0; attempt < 40; attempt++) {
    state = await call("wepush_get_resource", { resource: "runs", id: run.id });
    if (state.endedAt) break;
    await delay(250);
  }
  assert.equal(state.counters.succeeded, 1, JSON.stringify(state));
  const results = await call("wepush_run_results", { runId: run.id });
  assert.equal(results.items[0].state, "SUCCEEDED");
  assert.match((await call("wepush_run_summary", { runId: run.id })).interpretation.succeeded, /未投递/);
  // P3 first-run practice uses this exact non-routable example domain with no
  // credentials. Validate the real Service accepts it and executes only Dry Run.
  const practiceAccount = await fetch(`${url}/api/v1/workspaces/ws_default/accounts`, {
    method: "POST", headers: { Authorization: `Bearer ${token}`, "Content-Type": "application/json" },
    body: JSON.stringify({ ...identity, name: "仅演练 · fixture · 账号", configuration: {
      baseUrl: "https://example.invalid", allowPrivateAddresses: false, auth: { type: "NONE" },
    } }),
  });
  assert.equal(practiceAccount.status, 201, "Reserved invalid domain must be accepted for Dry Run");
  const practiceAccountId = (await practiceAccount.json()).id;
  const practiceMessage = await call("wepush_create_message", { ...identity, name: "仅演练 · fixture · 消息",
    content: { method: "POST", path: "/demo/alert", headers: { "Content-Type": "application/json" },
      bodyTemplate: '{"title":"演练：系统告警","system":"{{system}}","level":"{{level}}"}' } });
  const practiceAudience = await call("wepush_create_audience", { name: "仅演练 · fixture · 受众", recipients: [
    { itemId: "demo-alert-1", fields: { system: "示例服务 A", level: "warning" } },
    { itemId: "demo-alert-2", fields: { system: "示例服务 B", level: "info" } },
  ] });
  const practiceJob = await call("wepush_create_job", { name: "仅演练 · fixture", accountId: practiceAccountId,
    messageId: practiceMessage.id, audienceId: practiceAudience.id });
  const practiceRun = await call("wepush_dry_run", { jobId: practiceJob.id, idempotencyKey: randomUUID() });
  let practiceState;
  for (let attempt = 0; attempt < 60; attempt++) {
    practiceState = await call("wepush_get_resource", { resource: "runs", id: practiceRun.id });
    if (practiceState.endedAt) break;
    await delay(250);
  }
  assert.equal(practiceState.dryRun, true);
  assert.equal(practiceState.counters.succeeded, 2, "First-run practice must validate both synthetic recipients");
  assert.equal(practiceState.counters.total, 2);
  console.log("P3 first-run example validated both synthetic recipients via isolated Service (Dry Run only).");
  const scopedToken = await fetch(`${url}/api/v1/workspaces/ws_default/api-tokens`, {
    method: "POST", headers: { Authorization: `Bearer ${token}`, "Content-Type": "application/json" },
    body: JSON.stringify({ name: "AI smoke viewer", role: "VIEWER", ttl: "P1D" }),
  });
  assert.equal(scopedToken.status, 201);
  const viewerCredential = await scopedToken.json();
  const viewer = new Client({ name: "wepush-service-viewer", version: "1" });
  try {
    await viewer.connect(new StdioClientTransport({ command: process.execPath, args: [resolve("dist/wepush-ai.mjs"), "mcp"],
      env: { WEPUSH_SERVICE_URL: url, WEPUSH_API_TOKEN: viewerCredential.token }, stderr: "pipe" }));
    const identity = await viewer.callTool({ name: "wepush_session", arguments: {} });
    assert.equal(JSON.parse(identity.content[0].text).role, "VIEWER");
    assert.ok(!JSON.stringify(identity).includes(viewerCredential.token));
    const found = await viewer.callTool({ name: "wepush_get_resource", arguments: { resource: "accounts", id: account.id } });
    assert.equal(JSON.parse(found.content[0].text).configurationOmitted, true);
    const denial = await viewer.callTool({ name: "wepush_dry_run", arguments: { jobId: job.id, idempotencyKey: randomUUID() } });
    assert.equal(denial.isError, true);
    assert.match(denial.content[0].text, /无写操作权限/);
  } finally { await viewer.close(); }
  assert.equal(delivered, 0, "Dry Run and denied writes must not contact the delivery endpoint");
  console.log("Real Service MCP smoke passed: scoped viewer read-only, authenticated drafts, preview, paired-key guard, idempotent Dry Run and results; zero deliveries.");
} finally {
  await client.close();
  service.kill("SIGTERM");
  const killed = setTimeout(() => service.kill("SIGKILL"), 5000);
  await exited;
  clearTimeout(killed);
  await new Promise((done) => provider.close(done));
  await rm(root, { recursive: true, force: true });
}
