import { createHash } from "node:crypto";
import { z } from "zod";
import { connection } from "./config.mjs";

const id = z.string().regex(/^[A-Za-z0-9_-][A-Za-z0-9._-]{0,127}$/);
const name = z.string().trim().min(1).max(200);
const document = z.record(z.string(), z.unknown());
const resource = z.enum(["accounts", "messages", "audiences", "jobs", "runs"]);
const page = { cursor: z.string().max(2048).optional(), limit: z.number().int().min(1).max(100).default(25) };
const key = z.string().min(1).max(128).regex(/^[\x21-\x7e]+$/)
  .describe("为本次操作生成唯一键（例如 UUID）；超时后重试必须复用原键，不得换键重新发送。");

class ServiceError extends Error {
  constructor(status, hint) { super(`WePush HTTP ${status}。${hint}`); this.status = status; }
}

// Account configuration may contain credentials or private endpoint details. The
// assistant needs identity and status, not credentials, to select an account.
// Bind a preview to exactly one idempotency key even when Skill runs each call
// in a new process. A different key can otherwise create a second live run.
const previewKey = (token) => "ai-confirm-" + createHash("sha256").update(token).digest("hex");

function safeAccount(value) {
  if (!value || typeof value !== "object") return value;
  const { configuration, ...metadata } = value;
  return { ...metadata, ...(configuration !== undefined ? { configurationOmitted: true } : {}) };
}

export function createTools(options, fetcher = fetch) {
  const config = connection(options);
  const workspacePath = `/api/v1/workspaces/${config.workspace}`;
  const tools = new Map();
  async function request(path, method = "GET", body, idempotencyKey) {
    const headers = { Accept: "application/json, application/schema+json" };
    if (options.token) headers.Authorization = `Bearer ${options.token}`;
    if (body !== undefined) headers["Content-Type"] = "application/json";
    if (idempotencyKey) headers["Idempotency-Key"] = idempotencyKey;
    let response;
    try {
      response = await fetcher(`${config.url}${path}`, { method, headers, redirect: "error",
        body: body === undefined ? undefined : JSON.stringify(body), signal: AbortSignal.timeout(30_000) });
    } catch {
      throw new Error(method === "GET" ? "无法连接 WePush Service；请检查地址和服务状态。"
        : "WePush 请求未取得响应，操作结果未知。先查询状态；重试发送必须使用同一 Idempotency-Key。");
    }
    // Keep credentials, channel configuration and server stack traces out of error text.
    if (!response.ok) {
      const hint = response.status === 401 ? "请检查 AI 客户端进程环境中的 WEPUSH_API_TOKEN 是否有效、未撤销或过期。"
        : response.status === 403 ? "当前 Token 没有此 Workspace 的操作权限。"
          : response.status === 409 ? "资源状态或幂等键冲突；请查询已有操作结果。"
            : response.status === 404 ? "资源不存在或当前 Service 不支持该接口；请查询资源和版本。"
          : response.status === 422 || response.status === 400 ? "输入或资源版本校验未通过；请读取 Schema、核对内容及确认令牌。"
          : response.status === 429 ? "请求受限；先查询状态，不要自动重复创建或发送。"
          : response.status >= 500 ? "Service 或渠道异常；写操作状态可能未知，请先查询既有结果。"
          : "请在 WePush 中检查资源、参数和确认令牌；不要自动重复创建或发送。";
      await response.body?.cancel().catch(() => {});
      throw new ServiceError(response.status, hint);
    }
    if (response.status === 204) return { ok: true };
    try { return await response.json(); } catch {
      throw new Error(method === "GET" ? "Service 返回无法解析的响应；请检查版本和连接。"
        : "Service 返回无法解析的响应，操作结果未知；请先查询状态，不要重复发送。");
    }
  }
  async function session() {
    try {
      const value = await request("/api/v1/session");
      if (!Array.isArray(value?.workspaces)) throw new Error("Service 身份响应无效，不能确认 Workspace 权限。");
      const current = value.workspaces.find((workspace) => workspace.id === config.workspace);
      const role = ["ADMIN", "OPERATOR", "VIEWER"].includes(current?.role) ? current.role : null;
      return { workspaceId: config.workspace, workspaceName: current?.name, role,
        securityEnabled: value.securityEnabled === true, systemAdministrator: value.systemAdministrator === true,
        canRead: role !== null, canWrite: role === "ADMIN" || role === "OPERATOR", legacy: false };
    } catch (error) {
      if (!(error instanceof ServiceError) || error.status !== 404) throw error;
      // Older Service versions do not expose /session. Never invent a role;
      // actual requests remain authorized by the Service.
      return { workspaceId: config.workspace, role: null, canRead: null, canWrite: null, legacy: true };
    }
  }
  const ws = (path, method, body, idempotencyKey) => request(workspacePath + path, method, body, idempotencyKey);
  function add(name, description, shape, readOnly, handler, destructive = false) {
    const schema = z.strictObject(shape);
    tools.set(name, { name, description, schema, annotations: { readOnlyHint: readOnly,
      destructiveHint: destructive, idempotentHint: readOnly, openWorldHint: true },
      call: async (args) => {
        const parsed = schema.safeParse(args);
        if (!parsed.success) throw new Error("工具参数无效；请使用 tools 查看 JSON Schema 并检查类型、必填字段和范围。");
        if (!readOnly) {
          const identity = await session();
          if (identity.canWrite === false) throw new Error("当前 Workspace 无写操作权限；需要 OPERATOR 或 ADMIN Token。");
        }
        return handler(parsed.data);
      } });
  }
  add("wepush_session", "只读检查绑定 Workspace 的当前身份角色和可执行操作；不会返回 Token 或其他 Workspace。", {}, true, session);
  add("wepush_system_info", "检查 Service 连接、版本和当前 Workspace 角色；受限 Token 不查询全局管理资源。", {}, true,
    async () => {
      const identity = await session();
      let info = {};
      try { info = await request("/api/v1/system/info"); }
      catch (error) { if (!(error instanceof ServiceError) || error.status !== 403) throw error; }
      return { ...info, ...identity };
    });
  add("wepush_list_providers", "列出可用渠道、精确实现版本和 Schema 地址。", {}, true,
    () => request("/api/v1/providers"));
  add("wepush_provider_schema", "创建资源前读取渠道的 account/message/recipient Schema，不要猜测字段或版本。",
    { providerId: id, providerVersion: id, kind: z.enum(["account", "message", "recipient"]) }, true,
    (a) => request(`/api/v1/providers/${a.providerId}/versions/${a.providerVersion}/schemas/${a.kind}`));
  add("wepush_list_resources", "分页查询当前 Workspace 的账号、消息、受众、任务或运行；保留 nextCursor 继续翻页。",
    { resource, ...page, name: z.string().max(200).optional(), status: z.string().max(40).optional() }, true,
    async ({ resource, ...filters }) => {
      const value = await ws(`/${resource}?${new URLSearchParams(Object.entries(filters).filter(([, v]) => v !== undefined))}`);
      return resource === "accounts" && Array.isArray(value?.items) ? { ...value, items: value.items.map(safeAccount) } : value;
    });
  add("wepush_get_resource", "按 ID 读取资源。发送前核对 job 的 messageId、accountId、audienceId 和消息内容。",
    { resource, id }, true, async (a) => {
      const value = await ws(`/${a.resource}/${a.id}`);
      return a.resource === "accounts" ? safeAccount(value) : value;
    });
  add("wepush_create_message", "创建消息草稿，不发送。content 必须符合 Provider Schema。",
    { name, providerId: id, providerVersion: id, content: document }, false, (a) => ws("/messages", "POST", a));
  add("wepush_create_audience", "创建最多 1000 条的受众，不发送。大批量导入请使用 WePush 的 CSV/TXT 导入。",
    { name, recipients: z.array(z.strictObject({ itemId: id, fields: document })).min(1).max(1000) }, false,
    (a) => ws("/audiences", "POST", a));
  add("wepush_create_job", "使用已配置的渠道账号、消息和受众创建任务，不自动发送或调度。",
    { name, accountId: id, messageId: id, audienceId: id, policies: document.optional(), enabled: z.boolean().default(true) }, false,
    (a) => ws("/jobs", "POST", a));
  add("wepush_dry_run", "执行 Dry Run，不实际发送。返回 Run 后查询状态与结果。",
    { jobId: id, idempotencyKey: key }, false,
    (a) => ws(`/jobs/${a.jobId}/runs`, "POST", { dryRun: true, reason: "ai-dry-run" }, a.idempotencyKey));
  add("wepush_prepare_run", "预览正式发送：返回账号、受众规模、策略、有效期和确认令牌，不发送。核对消息内容和用户授权后才可调用 send_run。",
    { jobId: id }, false, async (a) => {
      const readSnapshot = async () => {
        const job = await ws(`/jobs/${a.jobId}`);
        const messageId = id.safeParse(job?.messageId);
        if (job?.id !== a.jobId || !messageId.success) {
          throw new Error("Service 未返回可核对的任务及消息 ID；不能准备正式发送。");
        }
        const message = await ws(`/messages/${messageId.data}`);
        if (message?.id !== messageId.data || message.content === undefined) {
          throw new Error("Service 未返回可核对的消息内容；不能准备正式发送。");
        }
        return { job, message };
      };
      const before = await readSnapshot();
      const preview = await ws(`/jobs/${a.jobId}/run-confirmation`, "POST", {});
      if (typeof preview?.confirmationToken !== "string" || !preview.confirmationToken) throw new Error("Service 未返回有效发送确认令牌；不要发送。");
      const { job, message } = await readSnapshot();
      // Legacy preview shape lacks message ID/revision. Read both resources
      // before and after token creation and fail closed on any changed field.
      // Service revalidates its signed context again on actual submission.
      if (JSON.stringify(before.job) !== JSON.stringify(job) || JSON.stringify(before.message) !== JSON.stringify(message)
          || preview.jobId !== job.id || (preview.accountId !== undefined && preview.accountId !== job.accountId)
          || (preview.audienceId !== undefined && preview.audienceId !== job.audienceId)
          || (preview.messageId !== undefined && preview.messageId !== message.id)
          || (preview.messageRevision !== undefined && preview.messageRevision !== message.revision)) {
        throw new Error("任务或消息在准备期间发生变化；预览已作废，不会返回确认令牌，请重新核对。");
      }
      return { ...preview, workspaceId: config.workspace, idempotencyKey: previewKey(preview.confirmationToken),
        message: { id: message.id, name: message.name, revision: message.revision, content: message.content },
        confirmationRequired: true, warning: "预览不构成授权。核对完整内容、渠道、受众和有效期后，须由用户明确同意实际发送。" };
    });
  add("wepush_send_run", "正式向收件人发送消息。仅用于用户已明确授权的内容、渠道和受众；先 prepare_run。超时不得换幂等键重试。",
    { jobId: id, confirmationToken: z.string().min(1).max(8192), idempotencyKey: key,
      userConfirmed: z.literal(true).describe("用户已明确授权本次实际发送；预览、测试或准备请求不构成发送授权。") }, false,
    (a) => {
      if (a.idempotencyKey !== previewKey(a.confirmationToken)) {
        throw new Error("正式发送必须使用 prepare_run 返回的原确认令牌及配对幂等键；若已发送或超时，请先查询结果，不要重新准备发送。");
      }
      return ws(`/jobs/${a.jobId}/runs`, "POST", { dryRun: false, reason: "ai-confirmed-send", confirmationToken: a.confirmationToken }, a.idempotencyKey);
    }, true);
  add("wepush_run_summary", "只读查看 Run 状态和计数的含义。成功代表测试通过或渠道受理，不代表真实送达；UNKNOWN 不自动重发。",
    { runId: id }, true, async ({ runId }) => {
      const run = await ws(`/runs/${runId}`);
      return { ...run, interpretation: { succeeded: run.dryRun ? "Dry Run 验证通过，未投递" : "渠道受理或执行成功，未必真实送达",
        unknown: "渠道结果未知；不要自动重发", terminal: Boolean(run.endedAt) } };
    });
  add("wepush_run_results", "分页查询 Run 的逐条结果；SUCCEEDED 不保证真实送达，UNKNOWN 表示渠道结果未知，不等同失败，不自动重发。",
    { runId: id, ...page }, true, ({ runId, ...filters }) => ws(`/runs/${runId}/items?${new URLSearchParams(Object.entries(filters).filter(([, v]) => v !== undefined))}`));
  add("wepush_run_command", "暂停、恢复或取消指定 Run。仅执行用户要求的操作，取消不撤回已经发送的消息。",
    { runId: id, command: z.enum(["pause", "resume", "cancel"]), idempotencyKey: key }, false,
    (a) => ws(`/runs/${a.runId}/commands/${a.command}`, "POST", {}, a.idempotencyKey), true);
  return tools;
}
