import { useCallback, useEffect, useMemo, useRef, useState, type ReactNode } from "react";
import { ApiError, type Account, type Audience, type Job, type LiveConfirmation, type Message, type ProviderSummary, type RecipientInput, type ResourcePage, type Run, type WePushClient } from "@wepush-next/api-client";
import { defaultsForSchema, SchemaForm, validateSchema, type JsonSchema } from "@wepush-next/schema-renderer";
import { Badge, Button, Spinner } from "@wepush-next/ui";
import "./push-wizard.css";
import { decodeAudienceText, detectDelimiter } from "./audience-input";
import { parseWizardRows, type WizardDelimiter, maxWizardText } from "./wizard-input";
import { TemplatePreview } from "./template-preview";
import { SecretSetupPanel } from "./secret-setup";

const steps = ["选择渠道", "配置账号", "编辑消息", "添加受众", "模拟测试", "正式发送"] as const;
const terminal = new Set(["SUCCEEDED", "PARTIAL", "FAILED", "CANCELLED"]);
const newResource = "__new__";
const pageLimit = 100;

export interface WizardDraftState { dirty: boolean; busy: boolean; hasPendingLive: boolean }
interface PushWizardProps {
  canWrite?: boolean;
  active?: boolean;
  onDraftStateChange?: (state: WizardDraftState) => void;
  client: WePushClient;
  workspaceId: string;
  providers: ProviderSummary[];
  canManageSecrets: boolean;
  onOpenRuns: () => void;
  onOpenAdvanced: () => void;
}

const supportsDryRun = (provider?: ProviderSummary) => Boolean(provider?.capabilities.some((capability) => capability.toLowerCase() === "dry_run"));
const providerKey = (provider: ProviderSummary) => `${provider.providerId}:${provider.implementationVersion}`;
const matchesProvider = (item: Account | Message, provider: ProviderSummary | undefined) => Boolean(provider && item.providerId === provider.providerId && item.providerVersion === provider.implementationVersion);
const errorMessage = (error: unknown) => error instanceof Error ? error.message : "操作未完成，请重试。";
const uncertainWrite = (error: unknown) => !(error instanceof ApiError) || error.status >= 500 || error.status === 408;
function requestKey(): string {
  return typeof crypto.randomUUID === "function" ? crypto.randomUUID() : Array.from(crypto.getRandomValues(new Uint8Array(16)), (byte) => byte.toString(16).padStart(2, "0")).join("");
}
const newName = (prefix: string) => `${prefix} ${new Date().toLocaleString()}`;

// Read pages until all currently selectable resources have been retrieved. Guard malformed cursor loops.
async function collect<T>(load: (cursor?: string) => Promise<ResourcePage<T>>): Promise<T[]> {
  const items: T[] = [];
  const seen = new Set<string>();
  let cursor: string | undefined;
  do {
    const result = await load(cursor);
    items.push(...result.items);
    cursor = result.page.nextCursor;
    if (!result.page.hasMore) return items;
    if (!cursor || seen.has(cursor)) throw new Error("资源分页异常，请刷新后重试。");
    seen.add(cursor);
    if (seen.size >= 100) throw new Error("资源数量过多，请从高级模式按名称筛选。");
  } while (cursor);
  return items;
}

const contactLabels: Record<string, string> = { email: "邮箱", phoneNumber: "手机号", mobile: "手机号", openId: "OpenID", userId: "成员 ID", partyId: "部门 ID", tagId: "标签 ID", itemId: "受众标识", name: "姓名" };
const contactLabel = (field: string) => contactLabels[field] ? `${contactLabels[field]} (${field})` : field;

function defaultColumns(schema: JsonSchema): string {
  const fields = Object.keys(schema.properties ?? {});
  if (schema.required?.length) return schema.required.join(", ");
  // For alternative recipients (e.g. WeCom userId/partyId/tagId), choose one default.
  return fields[0] ?? "itemId";
}

function pastedRecipients(value: string, columnText: string, schema: JsonSchema, delimiter: WizardDelimiter, hasHeader: boolean): { recipients: RecipientInput[]; error?: string } {
  const columns = columnText.split(/[,，]/).map((field) => field.trim());
  if (value.length > 2_000_000) return { recipients: [], error: "名单文本过大，请使用高级模式分批导入。" };
  if (!columns.length || columns.length > 100 || columns.some((field) => !/^[\w.-]{1,80}$/.test(field) || ["__proto__", "prototype", "constructor"].includes(field)) || new Set(columns).size !== columns.length) {
    return { recipients: [], error: "列名必须为不重复的字母、数字、下划线、点或短横线（逗号分隔）。" };
  }
  if ((schema.required ?? []).some((field) => !columns.includes(field))) return { recipients: [], error: "请包含渠道所需的所有字段。" };
  const alternatives = schema.anyOf ?? schema.oneOf;
  if (Array.isArray(alternatives) && alternatives.length && alternatives.every((choice: JsonSchema) => Array.isArray(choice.required)) &&
      !alternatives.some((choice: JsonSchema) => choice.required?.every((field) => columns.includes(field)))) {
    return { recipients: [], error: "列名必须包含渠道的一种有效收件人字段。" };
  }
  let rows: string[][];
  try { rows = parseWizardRows(value, delimiter).slice(hasHeader ? 1 : 0); } catch (cause) { return { recipients: [], error: errorMessage(cause) }; }
  if (rows.length > 5_000) return { recipients: [], error: "向导一次最多粘贴 5,000 行。请使用高级模式导入更大的文件。" };
  const recipients: RecipientInput[] = [];
  const seen = new Set<string>();
  const required = new Set(schema.required ?? []);
  for (const [index, row] of rows.entries()) {
    const cells = row.map((cell) => cell.trim());
    if (cells.length !== columns.length) return { recipients: [], error: `第 ${index + 1} 行列数错误。请核对分隔符和映射。` };
    if (!cells[0]) return { recipients: [], error: `第 ${index + 1} 行第一列不能为空。` };
    const entries: [string, unknown][] = [];
    for (const [i, column] of columns.entries()) {
      const cell = cells[i] ?? "";
      const field = schema.properties?.[column];
      if (column === "itemId" && !field) continue;
      if (!cell && required.has(column)) return { recipients: [], error: `第 ${index + 1} 行 ${contactLabel(column)} 不能为空。` };
      if (!cell) continue;
      let parsed: unknown = cell;
      if (field?.type === "number" || field?.type === "integer") {
        parsed = Number(cell);
        if (!Number.isFinite(parsed) || (field.type === "integer" && !Number.isInteger(parsed))) return { recipients: [], error: `第 ${index + 1} 行 ${contactLabel(column)} 不是有效数字。` };
      } else if (field?.type === "boolean") {
        if (!/^(true|false)$/i.test(cell)) return { recipients: [], error: `第 ${index + 1} 行 ${contactLabel(column)} 应为 true 或 false。` };
        parsed = cell.toLowerCase() === "true";
      } else if (field?.type === "object" || field?.type === "array") {
        return { recipients: [], error: `第 ${index + 1} 行 ${contactLabel(column)} 是结构化字段，请使用高级导入。` };
      }
      if (field?.format === "email" && !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(cell)) return { recipients: [], error: `第 ${index + 1} 行邮箱格式无效。` };
      if (typeof field?.pattern === "string") {
        let valid = true;
        try { valid = new RegExp(field.pattern, "u").test(cell); } catch { /* Service validates vendor patterns */ }
        if (!valid) return { recipients: [], error: `第 ${index + 1} 行 ${contactLabel(column)} 格式无效。` };
      }
      if (field?.enum && !field.enum.includes(parsed)) return { recipients: [], error: `第 ${index + 1} 行 ${contactLabel(column)} 不在可选值中。` };
      entries.push([column, parsed]);
    }
    // itemId is deterministic within the snapshot; refuse duplicates rather than silently drop recipients.
    const identity = columns.includes("itemId") ? cells[columns.indexOf("itemId")]! : cells[0]!;
    if (!identity) return { recipients: [], error: `第 ${index + 1} 行受众标识不能为空。` };
    if (seen.has(identity)) return { recipients: [], error: `第 ${index + 1} 行受众标识重复，请核对。` };
    seen.add(identity);
    const fields = Object.fromEntries(entries);
    const invalid = validateSchema(schema, fields)[0];
    if (invalid) return { recipients: [], error: `第 ${index + 1} 行 ${contactLabel(invalid.path)}：${invalid.message}` };
    recipients.push({ itemId: identity, fields });
  }
  return { recipients };
}

function Field({ label, children }: { label: string; children: ReactNode }) {
  return <label className="simple-field"><span>{label}</span>{children}</label>;
}

export function PushWizard(props: PushWizardProps) {
  const [revision, setRevision] = useState(0);
  return <WizardFlow key={revision} {...props} onReset={() => setRevision(value => value + 1)} />;
}
function WizardFlow({ client, workspaceId, providers, canManageSecrets, onOpenRuns, onOpenAdvanced, canWrite = true, active = true, onDraftStateChange, onReset }: PushWizardProps & { onReset: () => void }) {
  const [step, setStep] = useState(0);
  const [providerId, setProviderId] = useState("");
  const selected = providers.find((provider) => providerKey(provider) === providerId);
  const [initialName] = useState(() => newName("推送"));
  const [name, setName] = useState(initialName);
  const [account, setAccount] = useState<Account>();
  const [message, setMessage] = useState<Message>();
  const [audience, setAudience] = useState<Audience>();
  const [accounts, setAccounts] = useState<Account[]>([]);
  const [messages, setMessages] = useState<Message[]>([]);
  const [audiences, setAudiences] = useState<Audience[]>([]);
  const [accountChoice, setAccountChoice] = useState(newResource);
  const [messageChoice, setMessageChoice] = useState(newResource);
  const [audienceChoice, setAudienceChoice] = useState(newResource);
  const [accountName, setAccountName] = useState("");
  const [messageName, setMessageName] = useState("");
  const [audienceName, setAudienceName] = useState("");
  const [accountSchema, setAccountSchema] = useState<JsonSchema>();
  const [messageSchema, setMessageSchema] = useState<JsonSchema>();
  const [recipientSchema, setRecipientSchema] = useState<JsonSchema>();
  const [accountValue, setAccountValue] = useState<Record<string, unknown>>({});
  const [messageValue, setMessageValue] = useState<Record<string, unknown>>({});
  const [recipientColumns, setRecipientColumns] = useState("itemId");
  const [pasted, setPasted] = useState("");
  const [delimiter, setDelimiter] = useState<WizardDelimiter>("\t");
  const [hasHeader, setHasHeader] = useState(false);
  const [loadingCsv, setLoadingCsv] = useState(false);
  const csvSequence = useRef(0);
  const [loading, setLoading] = useState(false);
  const [loadError, setLoadError] = useState<string>();
  const [reload, setReload] = useState(0);
  const [error, setError] = useState<string>();
  const [busy, setBusy] = useState(false);
  const actionLock = useRef(false);
  const [job, setJob] = useState<Job>();
  const [uncertain, setUncertain] = useState<number>();
  const [dry, setDry] = useState<Run>();
  const [dryKey, setDryKey] = useState<string>();
  const [pollError, setPollError] = useState<string>();
  const [confirmation, setConfirmation] = useState<LiveConfirmation>();
  const [accepted, setAccepted] = useState(false);
  const [live, setLive] = useState<Run>();
  const [liveAttempt, setLiveAttempt] = useState<{ token: string; key: string }>();
  const [clockTick, setClockTick] = useState(Date.now());
  const [stale, setStale] = useState(false);
  const [connectionResult, setConnectionResult] = useState<{ successful: boolean; diagnostic: string }>();

  const dirty = Boolean(!live && (providerId || name !== initialName || step || job || dryKey || uncertain !== undefined || liveAttempt));
  const pendingLive = Boolean(liveAttempt && !live);
  // A terminal Dry Run has already persisted the job, selected resources and
  // results. Closing the page loses only an unused confirmation/step position,
  // not unsaved business data. Keep the guard for interrupted, uncertain or
  // genuinely unsaved input, including an ambiguous live request.
  const requiresDraftProtection = dirty && (!job || !dry || !terminal.has(dry.state)
    || Boolean(dryKey) || pendingLive || uncertain !== undefined || busy || loadingCsv);
  useEffect(() => {
    onDraftStateChange?.({ dirty: requiresDraftProtection, busy: busy || loadingCsv, hasPendingLive: pendingLive });
  }, [requiresDraftProtection, busy, loadingCsv, pendingLive, onDraftStateChange]);
  useEffect(() => {
    if (!requiresDraftProtection) return;
    function warn(event: BeforeUnloadEvent) { event.preventDefault(); event.returnValue = ""; }
    window.addEventListener("beforeunload", warn);
    return () => window.removeEventListener("beforeunload", warn);
  }, [requiresDraftProtection]);
  useEffect(() => {
    if (active && canWrite) return;
    setAccepted(false);
    // An unused token is never retained across leaving the wizard. An attempted
    // send can only be retried with the exact original key, not a new token.
    if (step === 5 && !liveAttempt) { setConfirmation(undefined); setStep(4); }
  }, [active, canWrite, step, liveAttempt]);

  async function pickCsv(file: File) {
    const sequence = ++csvSequence.current;
    setLoadingCsv(true); setError(undefined);
    try {
      if (file.size > maxWizardText || !file.size) throw new Error("请选择不超过 2 MB 的 CSV/TSV/TXT，较大名单请使用高级模式。");
      const decoded = decodeAudienceText(new Uint8Array(await file.arrayBuffer()), "auto").text;
      if (sequence !== csvSequence.current) return;
      const detected = detectDelimiter(decoded);
      const rows = parseWizardRows(decoded, detected);
      if (!rows.length) throw new Error("名单为空。");
      setPasted(decoded); setDelimiter(detected); setHasHeader(true);
      setRecipientColumns(rows[0]!.join(", "));
    } catch (cause) { if (sequence === csvSequence.current) setError(errorMessage(cause)); }
    finally { if (sequence === csvSequence.current) setLoadingCsv(false); }
  }
  function resetWizard() {
    if (busy || loadingCsv || pendingLive || uncertain !== undefined || dryKey || (dry && !terminal.has(dry.state))) return;
    if (dirty && !window.confirm("清除当前会话内的向导草稿并重新开始？已保存到 Service 的资源和运行不会删除。")) return;
    onReset();
  }

  useEffect(() => {
    if (!active || step < 1 || step > 3 || !selected) return;
    const controller = new AbortController();
    let alive = true;
    setLoading(true); setLoadError(undefined);
    const read = async () => {
      switch (step) {
        case 1: {
          const [items, schema] = await Promise.all([
            collect((cursor) => client.accountPage({ cursor, limit: pageLimit, status: "ACTIVE" }, workspaceId, controller.signal)),
            accountSchema ? Promise.resolve(accountSchema) : client.providerSchema(selected.links.accountSchema, controller.signal) as Promise<JsonSchema>,
          ]);
          if (!alive) return;
          setAccounts(items.filter((item) => item.status === "ACTIVE" && matchesProvider(item, selected)));
          if (!accountSchema) { setAccountSchema(schema); setAccountValue(defaultsForSchema(schema)); }
          break;
        }
        case 2: {
          const [items, schema] = await Promise.all([
            collect((cursor) => client.messagePage({ cursor, limit: pageLimit, status: "ACTIVE" }, workspaceId, controller.signal)),
            messageSchema ? Promise.resolve(messageSchema) : client.providerSchema(selected.links.messageSchema, controller.signal) as Promise<JsonSchema>,
          ]);
          if (!alive) return;
          setMessages(items.filter((item) => item.status === "ACTIVE" && matchesProvider(item, selected)));
          if (!messageSchema) { setMessageSchema(schema); setMessageValue(defaultsForSchema(schema)); }
          break;
        }
        case 3: {
          const [items, schema] = await Promise.all([
            collect((cursor) => client.audiencePage({ cursor, limit: pageLimit, status: "ACTIVE" }, workspaceId, controller.signal)),
            recipientSchema ? Promise.resolve(recipientSchema) : client.providerSchema(selected.links.recipientSchema, controller.signal) as Promise<JsonSchema>,
          ]);
          if (!alive) return;
          setAudiences(items.filter((item) => item.status === "ACTIVE" && item.recordCount > 0));
          if (!recipientSchema) { setRecipientSchema(schema); setRecipientColumns(defaultColumns(schema)); }
        }
      }
    };
    void read().catch((e) => { if (alive) setLoadError(errorMessage(e)); }).finally(() => { if (alive) setLoading(false); });
    return () => { alive = false; controller.abort(); };
    // Provider/schema are initialized once for each selected channel. Reload only on entry/retry.
  }, [client, workspaceId, providerId, step, reload, active]);

  const dryId = dry?.id;
  const dryDone = dry ? terminal.has(dry.state) : false;
  useEffect(() => {
    if (!active || !dryId || dryDone) return;
    const controller = new AbortController();
    let timer: number | undefined;
    let alive = true;
    async function poll() {
      try {
        const result = await client.run(dryId!, workspaceId, controller.signal);
        if (!alive) return;
        setDry(result); setPollError(undefined);
        if (terminal.has(result.state)) return;
      } catch (e) { if (alive) setPollError(errorMessage(e)); }
      if (alive) timer = window.setTimeout(() => void poll(), 1_200);
    }
    void poll();
    return () => { alive = false; controller.abort(); window.clearTimeout(timer); };
  }, [client, workspaceId, dryId, dryDone, active]);
  useEffect(() => {
    if (!active || !confirmation) return;
    setClockTick(Date.now());
    const timer = window.setInterval(() => setClockTick(Date.now()), 1_000);
    return () => window.clearInterval(timer);
  }, [confirmation, active]);

  const dryPassed = Boolean(dry && dry.dryRun && dry.state === "SUCCEEDED" && dry.counters.total > 0 &&
    dry.counters.total === audience?.recordCount && dry.counters.succeeded === dry.counters.total && !dry.counters.failed && !dry.counters.unknown && !dry.counters.unsent && !dry.counters.skipped);
  const expired = Boolean(confirmation && !(Date.parse(confirmation.expiresAt) > clockTick));
  const recipientPreview = useMemo(() => recipientSchema ? pastedRecipients(pasted, recipientColumns, recipientSchema, delimiter, hasHeader) : { recipients: [] }, [recipientSchema, pasted, recipientColumns, delimiter, hasHeader]);

  const act = useCallback(async (operation: () => Promise<void>, description?: string) => {
    if (!canWrite || !active || actionLock.current) return;
    actionLock.current = true; setBusy(true); setError(undefined);
    try { await operation(); }
    catch (e) { setError(`${description ? `${description}：` : ""}${errorMessage(e)}`); }
    finally { actionLock.current = false; setBusy(false); }
  }, [canWrite, active]);

  function chooseProvider(key: string) {
    if (providerId === key) return;
    setProviderId(key); setAccount(undefined); setMessage(undefined); setAudience(undefined);
    setAccountChoice(newResource); setMessageChoice(newResource); setAudienceChoice(newResource);
    setAccountSchema(undefined); setMessageSchema(undefined); setRecipientSchema(undefined);
    setAccountName(`${providers.find((provider) => providerKey(provider) === key)?.displayName ?? "渠道"} 账号`);
    setMessageName(`${name} 消息`); setAudienceName(`${name} 受众`);
    setPasted(""); setHasHeader(false); setDelimiter("\t"); setConnectionResult(undefined); setError(undefined);
  }

  async function nextAccount() {
    if (!selected) return;
    if (accountChoice === newResource) {
      const created = await client.createAccount({ name: accountName.trim(), providerId: selected.providerId,
        providerVersion: selected.implementationVersion, configuration: accountValue }, workspaceId).catch((e: unknown) => { if (uncertainWrite(e)) setUncertain(1); throw e; });
      setAccount(created); setAccountChoice(created.id); setAccounts((items) => [...items, created]);
      setAccountValue({}); // discard credential entry after saving
    } else {
      const chosen = accounts.find((item) => item.id === accountChoice);
      if (!chosen) throw new Error("请选择有效账号。");
      setAccount(chosen);
    }
    setUncertain(undefined); setStep(2);
  }

  async function nextMessage() {
    if (!selected) return;
    if (messageChoice === newResource) {
      const created = await client.createMessage({ name: messageName.trim(), providerId: selected.providerId,
        providerVersion: selected.implementationVersion, content: messageValue }, workspaceId).catch((e: unknown) => { if (uncertainWrite(e)) setUncertain(2); throw e; });
      setMessage(created); setMessageChoice(created.id); setMessages((items) => [...items, created]);
    } else {
      const chosen = messages.find((item) => item.id === messageChoice);
      if (!chosen) throw new Error("请选择有效消息。");
      setMessage(chosen);
    }
    setUncertain(undefined); setStep(3);
  }

  async function nextAudience() {
    if (audienceChoice === newResource) {
      if ("error" in recipientPreview && recipientPreview.error) throw new Error(recipientPreview.error);
      if (!recipientPreview.recipients.length) throw new Error("至少添加一位受众。");
      const created = await client.createAudience({ name: audienceName.trim(), recipients: recipientPreview.recipients }, workspaceId).catch((e: unknown) => { if (uncertainWrite(e)) setUncertain(3); throw e; });
      setAudience(created); setAudienceChoice(created.id); setAudiences((items) => [...items, created]); setPasted("");
    } else {
      const chosen = audiences.find((item) => item.id === audienceChoice);
      if (!chosen) throw new Error("请选择有效受众。");
      setAudience(chosen);
    }
    setUncertain(undefined); setStep(4);
  }

  async function simulate() {
    if (!account || !message || !audience || !selected) return;
    let currentJob = job;
    if (!currentJob) {
      currentJob = await client.createJob({ name: name.trim(), accountId: account.id, messageId: message.id,
        audienceId: audience.id, enabled: true }, workspaceId).catch((e: unknown) => { if (uncertainWrite(e)) setUncertain(4); throw e; });
      setJob(currentJob);
    }
    const key = dryKey ?? requestKey();
    setDryKey(key);
    const result = await client.createRun(currentJob.id, { dryRun: true, reason: "push-wizard-test" }, key, workspaceId);
    setDry(result); setDryKey(undefined);
  }

  // The server binds a live token to revisions; also reject visibly changed inputs since the test.
  async function prepareConfirmation() {
    if (!job || !account || !message || !audience || !dryPassed || stale) return;
    setAccepted(false); setConfirmation(undefined);
    const next = await client.confirmRun(job.id, workspaceId);
    const [currentAccounts, currentMessages, currentAudiences, currentJobs] = await Promise.all([
      collect((cursor) => client.accountPage({ cursor, limit: pageLimit, name: account.name }, workspaceId)),
      collect((cursor) => client.messagePage({ cursor, limit: pageLimit, name: message.name }, workspaceId)),
      collect((cursor) => client.audiencePage({ cursor, limit: pageLimit, name: audience.name }, workspaceId)),
      collect((cursor) => client.jobPage({ cursor, limit: pageLimit, name: job.name }, workspaceId)),
    ]);
    const sameAccount = currentAccounts.find((item) => item.id === account.id);
    const sameMessage = currentMessages.find((item) => item.id === message.id);
    const sameAudience = currentAudiences.find((item) => item.id === audience.id);
    const sameJob = currentJobs.find((item) => item.id === job.id);
    if (sameAccount?.version !== account.version || sameAccount.status !== "ACTIVE" ||
        sameMessage?.version !== message.version || sameMessage.contentHash !== message.contentHash || sameMessage.status !== "ACTIVE" ||
        sameAudience?.snapshotId !== audience.snapshotId || sameAudience.version !== audience.version || sameAudience.status !== "ACTIVE" ||
        sameJob?.version !== job.version || !sameJob.enabled || sameJob.archived || sameJob.accountId !== account.id || sameJob.messageId !== message.id || sameJob.audienceId !== audience.id ||
        next.jobId !== job.id || next.accountId !== account.id || next.audienceId !== audience.id || next.audienceCount !== audience.recordCount || next.estimatedItems !== audience.recordCount ||
        next.providerId !== account.providerId || next.providerVersion !== account.providerVersion) {
      setStale(true);
      throw new Error("资源在模拟测试后发生变化。为防止误发，请到高级模式重新核对并测试，或重新开始。");
    }
    if (!(Date.parse(next.expiresAt) > Date.now()) || !next.confirmationToken) throw new Error("发送确认已失效，请重新获取。");
    setConfirmation(next); setStep(5);
  }

  async function send() {
    if (!confirmation || !job || !accepted || !dryPassed || stale || live || !(Date.parse(confirmation.expiresAt) > Date.now())) return;
    const attempt = liveAttempt ?? { token: confirmation.confirmationToken, key: requestKey() };
    if (attempt.token !== confirmation.confirmationToken) throw new Error("请在运行中心核对之前的发送结果，避免重复发送。");
    setLiveAttempt(attempt);
    try {
      const result = await client.createRun(job.id, { dryRun: false, reason: "push-wizard-live", confirmationToken: attempt.token }, attempt.key, workspaceId);
      if (result.dryRun) throw new Error("Service 返回的运行类型不一致，请在运行中心核对。");
      setLive(result); setAccepted(false);
    } catch (e) {
      // The service verifies the token before idempotency replay. Never acquire a new token/key after
      // an ambiguous attempt; offer only exact replay while the original token is valid.
      if (e instanceof ApiError && e.status === 409) throw new Error("正式发送确认冲突或已失效。请先在运行中心核对是否已经创建真实运行，不要重复发送。");
      throw new Error(`${errorMessage(e)}。发送结果可能未返回，请优先在运行中心核对；重新提交将使用相同确认和幂等键。`);
    }
  }

  function back() {
    if (uncertain !== undefined) return;
    setError(undefined); setLoadError(undefined); setConnectionResult(undefined);
    if (step === 5) { if (!liveAttempt) { setConfirmation(undefined); setAccepted(false); setStep(4); } return; }
    if (!job && step > 0) setStep(step - 1);
  }
  function openAdvanced() { onOpenAdvanced(); }

  const validChoice = canWrite && (uncertain === step && (step === 1 ? accountChoice === newResource : step === 2 ? messageChoice === newResource : audienceChoice === newResource) ? false : step === 1 ? accountChoice === newResource ? Boolean(accountSchema && accountName.trim() && !validateSchema(accountSchema, accountValue).length) : accounts.some((item) => item.id === accountChoice)
    : step === 2 ? messageChoice === newResource ? Boolean(messageSchema && messageName.trim() && !validateSchema(messageSchema, messageValue).length) : messages.some((item) => item.id === messageChoice)
    : audienceChoice === newResource ? Boolean(audienceName.trim() && recipientPreview.recipients.length && !("error" in recipientPreview && recipientPreview.error)) : audiences.some((item) => item.id === audienceChoice));

  return <div className="page resource-page push-wizard">
    <section className="page-heading page-heading--compact">
      <div><p className="eyebrow">GUIDED DELIVERY</p><h2>新建推送</h2><p>选渠道、编辑内容、添加受众。先做不发送真实消息的模拟测试，再决定是否正式发送。</p></div>
      <div className="heading-actions"><Button onClick={resetWizard} disabled={busy || loadingCsv || pendingLive || uncertain !== undefined || Boolean(dryKey) || Boolean(dry && !dryDone) || (!dirty && !live)}>重新开始</Button><Button onClick={openAdvanced} disabled={busy}>高级模式</Button></div>
    </section>
    <ol className="wizard-progress" aria-label="推送步骤">{steps.map((label, index) => <li key={label} aria-current={index === step ? "step" : undefined} data-complete={index < step}><span>{index < step ? "✓" : index + 1}</span><strong>{label}</strong></li>)}</ol>
    <div className="wizard-layout">
      <section className="panel composer-panel wizard-card" aria-labelledby="wizard-step-title">
        <h3 id="wizard-step-title">{steps[step]}</h3>{!canWrite ? <p className="api-description">仅查看权限，无法创建资源或发送。</p> : null}
        {error ? <div className="inline-error" role="alert">{error}</div> : null}
        {uncertain === step ? <div className="wizard-live-warning"><strong>上次保存结果未确认</strong><p>为了避免重复创建，不会自动再次提交。{step === 4 ? "请先在高级模式的任务列表中核对任务，随后从已有任务测试。" : "请重新读取已有资源，确认是否已保存，并选择已有资源继续。"}</p>{step < 4 ? <Button disabled={busy} onClick={() => setReload((value) => value + 1)}>重新读取资源</Button> : null}</div> : null}
        {loading ? <div className="loading-row"><Spinner />正在读取渠道资源…</div> : null}
        {loadError ? <div className="inline-error" role="alert">{loadError} <Button onClick={() => setReload((value) => value + 1)} disabled={busy}>重新加载</Button></div> : null}
        {step === 0 ? <>
          <Field label="推送名称"><input value={name} onChange={(event) => setName(event.currentTarget.value)} maxLength={150} /></Field>
          <div className="wizard-provider-options" role="group" aria-label="发送渠道">{providers.map((provider) => <button className="wizard-provider-option" type="button" key={providerKey(provider)} aria-pressed={providerId === providerKey(provider)} disabled={!canWrite || !supportsDryRun(provider)} onClick={() => chooseProvider(providerKey(provider))}><span className="provider-logo">{provider.displayName.slice(0, 1)}</span><span><strong>{provider.displayName}</strong><small>{provider.providerId} · v{provider.implementationVersion}{!supportsDryRun(provider) ? " · 不支持模拟测试" : ""}</small></span></button>)}</div>
          {!providers.length ? <p className="api-description">还没有可用渠道。请先连接 Service，并在高级模式的 Providers 页面安装或发现渠道。</p> : null}
          <div className="form-actions"><Button variant="primary" disabled={!canWrite || !supportsDryRun(selected) || !name.trim()} onClick={() => { setError(undefined); setStep(1); }}>下一步</Button></div>
        </> : null}
        {step === 1 && accountSchema && !loading && !loadError ? <fieldset className="wizard-fieldset" disabled={busy || !canWrite || loadingCsv}>
          <p className="api-description">为 {selected?.displayName} 选择一个可用账号，或创建新账号。敏感配置仍使用 Secret 引用。</p>
          <Field label="渠道账号"><select value={accountChoice} onChange={(event) => { setAccountChoice(event.currentTarget.value); setConnectionResult(undefined); if (event.currentTarget.value === newResource && accountSchema) setAccountValue(defaultsForSchema(accountSchema)); }}><option value={newResource}>新建账号</option>{accounts.map((item) => <option key={item.id} value={item.id}>{item.name}</option>)}</select></Field>
          {accountChoice === newResource ? <>{active && canManageSecrets && canWrite ? <SecretSetupPanel client={client} workspaceId={workspaceId} /> : <p className="api-description">需要密钥时请联系 Workspace 管理员准备。</p>}<Field label="账号名称"><input value={accountName} onChange={(event) => setAccountName(event.currentTarget.value)} /></Field>{accountSchema ? <SchemaForm schema={accountSchema} value={accountValue} onChange={setAccountValue} disabled={busy} /> : null}</> : <>
            <Button onClick={() => void act(async () => { const result = await client.testAccount(accountChoice, "PT10S", workspaceId); setConnectionResult(result); }, "连接测试失败")}>测试已保存连接</Button>
            {connectionResult ? <p className={connectionResult.successful ? "inline-success" : "inline-error"} role="status">{connectionResult.successful ? "连接成功" : `连接失败：${connectionResult.diagnostic}`}</p> : null}
          </>}
          <div className="form-actions"><Button onClick={back} disabled={uncertain !== undefined}>上一步</Button><Button variant="primary" disabled={!validChoice || busy} onClick={() => void act(nextAccount, "保存或选择账号失败；若网络中断，请先到高级模式确认是否已保存")}>{accountChoice === newResource ? "保存账号并继续" : "下一步"}</Button></div>
        </fieldset> : null}
        {step === 2 && messageSchema && !loading && !loadError ? <fieldset className="wizard-fieldset" disabled={busy || !canWrite || loadingCsv}>
          <p className="api-description">选择已有消息，或使用当前渠道的动态表单编辑内容。</p>
          <Field label="消息模板"><select value={messageChoice} onChange={(event) => { setMessageChoice(event.currentTarget.value); if (event.currentTarget.value === newResource && messageSchema) setMessageValue(defaultsForSchema(messageSchema)); }}><option value={newResource}>新建消息</option>{messages.map((item) => <option key={item.id} value={item.id}>{item.name} · r{item.revision}</option>)}</select></Field>
          {messageChoice === newResource ? <><Field label="消息名称"><input value={messageName} onChange={(event) => setMessageName(event.currentTarget.value)} /></Field>{messageSchema ? <SchemaForm schema={messageSchema} value={messageValue} onChange={setMessageValue} disabled={busy} /> : null}</> : <details><summary>查看消息内容</summary><pre className="wizard-content-preview">{JSON.stringify(messages.find((item) => item.id === messageChoice)?.content, null, 2)}</pre></details>}
          <TemplatePreview content={messageChoice === newResource ? messageValue : messages.find(item => item.id === messageChoice)?.content ?? {}} />
          <div className="form-actions"><Button onClick={back} disabled={uncertain !== undefined}>上一步</Button><Button variant="primary" disabled={!validChoice || busy} onClick={() => void act(nextMessage, "保存或选择消息失败；若网络中断，请先到高级模式确认是否已保存")}>{messageChoice === newResource ? "保存消息并继续" : "下一步"}</Button></div>
        </fieldset> : null}
        {step === 3 && recipientSchema && !loading && !loadError ? <fieldset className="wizard-fieldset" disabled={busy || !canWrite || loadingCsv}>
          <Field label="受众名单"><select value={audienceChoice} onChange={(event) => setAudienceChoice(event.currentTarget.value)}><option value={newResource}>粘贴新名单</option>{audiences.map((item) => <option key={item.id} value={item.id}>{item.name} · {item.recordCount} 条</option>)}</select></Field>
          {audienceChoice === newResource ? <><Field label="受众名称"><input value={audienceName} onChange={(event) => setAudienceName(event.currentTarget.value)} /></Field>
            <div className="wizard-csv-options"><Field label="导入 CSV / TSV / TXT 文件"><input type="file" accept=".csv,.tsv,.txt" disabled={loadingCsv} onChange={event => { const input = event.currentTarget; const file = input.files?.[0]; if (file) void pickCsv(file).finally(() => { input.value = ""; }); }} /></Field>
            <Field label="名单分隔符"><select value={delimiter} onChange={event => setDelimiter(event.target.value as WizardDelimiter)}><option value={"\t"}>Tab</option><option value=",">逗号 CSV</option><option value=";">分号</option></select></Field>
            <label className="wizard-risk-checkbox"><input type="checkbox" checked={hasHeader} onChange={event => { const next = event.target.checked; setHasHeader(next); if (next) { try { const header = parseWizardRows(pasted, delimiter)[0]; if(header) setRecipientColumns(header.join(", ")); } catch (cause) { setError(errorMessage(cause)); } } }} />第一行是表头（不作为受众）</label></div>
            <Field label="名单列名"><input value={recipientColumns} onChange={(event) => setRecipientColumns(event.currentTarget.value)} /></Field>
            <p className="api-description">渠道字段：{Object.keys(recipientSchema?.properties ?? {}).map(contactLabel).join("、") || "无固定字段"}。列名按来源列顺序填写，用逗号分隔；可将原表头改为渠道字段名，第一列作为默认受众标识。额外列可作为消息变量。</p>
            <Field label="粘贴受众列表"><textarea rows={7} spellCheck={false} placeholder="每行一条；多列时从 Excel 复制 Tab 分隔内容" value={pasted} onChange={(event) => setPasted(event.currentTarget.value)} /></Field>
            {pasted.trim() && "error" in recipientPreview && recipientPreview.error ? <p className="inline-error" role="alert">{recipientPreview.error}</p> : null}
            <p aria-live="polite">有效名单 <strong>{recipientPreview.recipients.length}</strong> 条</p>
            {recipientPreview.recipients.length ? <details><summary>预览前 5 条（数据只在本地显示）</summary><div className="wizard-preview-table"><table><thead><tr><th>受众标识</th>{recipientColumns.split(/[,，]/).map(column => <th key={column}>{column.trim()}</th>)}</tr></thead><tbody>{recipientPreview.recipients.slice(0, 5).map(row => <tr key={row.itemId}><td>{row.itemId}</td>{recipientColumns.split(/[,，]/).map(column => <td key={column}>{String(row.fields[column.trim()] ?? "—")}</td>)}</tr>)}</tbody></table></div>{message ? <TemplatePreview content={message.content} sample={recipientPreview.recipients[0]!.fields} /> : null}</details> : null}
          </> : <p className="api-description">已选择现有快照。模拟测试会核验它是否符合当前渠道要求。</p>}
          <div className="form-actions"><Button onClick={back} disabled={uncertain !== undefined}>上一步</Button><Button variant="primary" disabled={!validChoice || busy || loadingCsv} onClick={() => void act(nextAudience, "保存或选择受众失败；若网络中断，请先到高级模式确认是否已保存")}>{audienceChoice === newResource ? "保存受众并继续" : "下一步"}</Button></div>
        </fieldset> : null}
        {step > 0 && step < 4 && (loading || loadError) ? <div className="form-actions"><Button onClick={back} disabled={busy || uncertain !== undefined}>上一步</Button></div> : null}
        {step === 4 ? <>
          <p className="api-description">Dry Run 只验证执行链路、模板和受众，不会发送真实消息，也不能保证真实渠道连接成功。测试成功后才能进入正式发送确认。</p>
          {!job && account ? <div className="wizard-connection-test"><Button disabled={!canWrite || busy || uncertain === 4} onClick={() => void act(async () => { const result = await client.testAccount(account.id, "PT10S", workspaceId); setConnectionResult(result); }, "连接测试失败")}>测试渠道连接（可选）</Button>{connectionResult ? <span className={connectionResult.successful ? "inline-success" : "inline-error"} role="status">{connectionResult.successful ? "连接成功" : `连接失败：${connectionResult.diagnostic}`}</span> : null}</div> : null}
          {job ? <p>任务已创建：<strong>{job.name}</strong></p> : null}
          {dry ? <div className="wizard-run-status" role="status"><Badge tone={dryPassed ? "success" : dryDone ? "warning" : "info"}>{dryPassed ? "模拟测试通过" : dryDone ? "模拟测试未通过" : "正在模拟测试"}</Badge><p>状态：{dry.state} · 总计 {dry.counters.total} · 成功 {dry.counters.succeeded} · 失败 {dry.counters.failed} · 未知 {dry.counters.unknown} · 未发送 {dry.counters.unsent} · 跳过 {dry.counters.skipped}</p>{!dryDone && dry.counters.total > 0 ? <progress aria-label="模拟测试进度" value={dry.counters.succeeded + dry.counters.failed + dry.counters.unknown + dry.counters.skipped} max={dry.counters.total} /> : null}</div> : null}
          {pollError ? <p className="inline-error" role="alert">状态读取失败（会自动重试）：{pollError}</p> : null}
          <div className="form-actions">
            {!job ? <Button onClick={back} disabled={busy || uncertain !== undefined}>上一步</Button> : null}
            {!dry || (dryDone && !dryPassed) ? <Button variant="primary" disabled={!canWrite || busy || stale || uncertain === 4} onClick={() => void act(simulate, "模拟测试未创建；若暂时断线，重试会复用同一幂等键。若任务尚未返回，请先核对高级模式")}>{busy ? "处理中…" : dry ? "重新模拟测试" : "开始模拟测试（Dry Run）"}</Button> : null}
            {dryPassed ? <Button variant="primary" disabled={!canWrite || busy || stale} onClick={() => void act(prepareConfirmation, "无法获取发送确认")}>进入正式发送确认</Button> : null}
            {job ? <Button onClick={onOpenRuns} disabled={busy}>查看运行中心</Button> : null}
          </div>
          {job ? <p className="api-description">已有任务可在高级模式中修改、调度或重新测试。离开向导不会删除已保存资源。</p> : null}
        </> : null}
        {step === 5 && confirmation ? <>
          {live ? <div className="inline-success" role="status">正式运行已创建，当前状态：{live.state}。请在运行中心查看真实发送进度和结果。</div> : <>
            <div className="wizard-live-warning"><strong>这一步将真正发送消息</strong><p>请核对发送渠道、账号、消息、受众人数和并发策略。收到真实消息的受众可能产生费用或其他影响。</p></div>
            <dl className="wizard-summary-data"><dt>渠道</dt><dd>{confirmation.providerId} · {confirmation.providerVersion}</dd><dt>账号</dt><dd>{confirmation.accountName}</dd><dt>消息</dt><dd>{message?.name} · r{message?.revision}</dd><dt>受众</dt><dd>{confirmation.audienceName} · {confirmation.estimatedItems} 条</dd><dt>并发/限速</dt><dd>{confirmation.targetConcurrency} · {confirmation.rateLimitPermits >= Number.MAX_SAFE_INTEGER ? "不限速" : `${confirmation.rateLimitPermits}/${confirmation.rateLimitPeriod}`}</dd><dt>确认有效期</dt><dd>{expired ? "已失效" : new Date(confirmation.expiresAt).toLocaleTimeString()}</dd></dl>
            <details><summary>查看消息内容与策略</summary><pre className="wizard-content-preview">{JSON.stringify({ message: message?.content, policies: confirmation.policies }, null, 2)}</pre></details>
            {!expired ? <label className="wizard-risk-checkbox"><input type="checkbox" checked={accepted} disabled={!canWrite || busy} onChange={(event) => setAccepted(event.currentTarget.checked)} />我已核对消息内容和实际收件人，确认发出真实消息。</label> : <p className="inline-error" role="alert">发送确认已过期。{liveAttempt ? "请在运行中心核对之前的提交是否已创建真实运行，不要重复发送。" : "返回后重新获取确认。"}</p>}
          </>}
          <div className="form-actions">
            {!live && !liveAttempt ? <Button onClick={back} disabled={busy}>取消正式发送</Button> : null}
            {!live ? <Button variant="danger" disabled={!canWrite || busy || !accepted || expired} onClick={() => void act(send)}>{busy ? "正在提交…" : liveAttempt ? "按原幂等键重试提交" : "确认并正式发送"}</Button> : null}
            <Button variant={live ? "primary" : "secondary"} disabled={busy} onClick={onOpenRuns}>查看运行中心</Button>
          </div>
        </> : null}
        {busy ? <div className="loading-row"><Spinner label="正在保存，请勿重复提交" />正在保存，请勿重复提交…</div> : null}
      </section>
      <aside className="panel composer-panel wizard-review" aria-label="推送摘要"><h3>本次推送摘要</h3><dl className="wizard-summary-data"><dt>名称</dt><dd>{name.trim() || "待填写"}</dd><dt>渠道</dt><dd>{selected?.displayName || "待选择"}</dd><dt>账号</dt><dd>{account?.name || "待配置"}</dd><dt>消息</dt><dd>{message?.name || "待编辑"}</dd><dt>受众</dt><dd>{audience ? `${audience.name} · ${audience.recordCount} 条` : "待添加"}</dd><dt>测试</dt><dd>{dryPassed ? "已通过" : "未通过"}</dd></dl><p className="api-description">资源在每步确认后保存到当前工作区。未保存内容仅保留在当前会话内存，导航回来可继续；关闭或切换身份/工作区后不会保留。只有最后明确确认才会创建正式运行。</p></aside>
    </div>
  </div>;
}
