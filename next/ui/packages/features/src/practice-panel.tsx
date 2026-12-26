import { useEffect, useRef, useState } from "react";
import { type ProviderSummary, type Run, type WePushClient, ApiError } from "@wepush-next/api-client";
import { Button, Badge } from "@wepush-next/ui";
import { PanelHeader } from "./feature-shared";

const examples = [
  { id: "alert", label: "系统告警", path: "/demo/alert", body: '{"title":"演练：系统告警","system":"{{system}}","level":"{{level}}"}',
    recipients: [{ itemId: "demo-alert-1", fields: { system: "示例服务 A", level: "warning" } }, { itemId: "demo-alert-2", fields: { system: "示例服务 B", level: "info" } }] },
  { id: "order", label: "订单通知", path: "/demo/order", body: '{"title":"演练：订单通知","order":"{{order}}","state":"{{state}}"}',
    recipients: [{ itemId: "demo-order-1", fields: { order: "DEMO-001", state: "已完成" } }, { itemId: "demo-order-2", fields: { order: "DEMO-002", state: "待处理" } }] },
] as const;

const terminal = new Set(["SUCCEEDED", "PARTIAL", "FAILED", "CANCELLED"]);
const guideUrl = "https://github.com/rememberber/WePush/blob/master/next/docs/quickstart-3min.md";

export function PracticePanel({ client, workspaceId, providers, canWrite, connected, onOpenRuns }: {
  client: WePushClient; workspaceId: string; providers: ProviderSummary[]; canWrite: boolean; connected: boolean; onOpenRuns: () => void;
}) {
  const provider = providers.find((item) => item.providerId === "wepush.http" && item.implementationVersion === "0.1.0" &&
    item.capabilities.some((capability) => capability.replace("-", "_").toLowerCase() === "dry_run"));
  const [exampleId, setExampleId] = useState<string>(examples[0].id);
  const selected = examples.find((item) => item.id === exampleId) ?? examples[0];
  const [phase, setPhase] = useState("尚未开始");
  const [attempted, setAttempted] = useState(false);
  const [name, setName] = useState("");
  const [run, setRun] = useState<Run>();
  const [message, setMessage] = useState("");
  const locked = useRef(false);
  const mounted = useRef(true);
  const controller = useRef<AbortController | null>(null);

  useEffect(() => {
    mounted.current = true;
    return () => { mounted.current = false; controller.current?.abort(); };
  }, []);

  useEffect(() => {
    if (!run || terminal.has(run.state)) return;
    const poll = new AbortController();
    const deadline = Date.now() + 60_000;
    let timer = 0;
    async function check() {
      if (poll.signal.aborted) return;
      if (Date.now() > deadline) { setMessage("暂未读取到终态。请到运行中心查询本次演练，不要重复提交。"); return; }
      try {
        const value = await client.run(run!.id, workspaceId, poll.signal);
        if (poll.signal.aborted) return;
        setRun(value);
        if (!terminal.has(value.state)) timer = window.setTimeout(check, 1200);
      } catch {
        if (!poll.signal.aborted) setMessage("状态读取失败，请到运行中心查询；不要重复创建演练。");
      }
    }
    timer = window.setTimeout(check, 1200);
    return () => { poll.abort(); window.clearTimeout(timer); };
  }, [client, workspaceId, run?.id, run?.state]);

  async function start() {
    if (!provider || !canWrite || !connected || locked.current) return;
    locked.current = true;
    setAttempted(true);
    const key = typeof crypto.randomUUID === "function" ? crypto.randomUUID() : Array.from(crypto.getRandomValues(new Uint8Array(16)), (byte) => byte.toString(16).padStart(2, "0")).join("");
    const prefix = `仅演练 · ${selected.label} · ${key.slice(0, 8)}`;
    setName(prefix);
    const operation = new AbortController(); controller.current = operation;
    const signal = operation.signal;
    const step = (value: string) => { if (mounted.current) setPhase(value); };
    try {
      step("创建示例账号");
      const account = await client.createAccount({ name: prefix + " · 账号", providerId: provider.providerId, providerVersion: provider.implementationVersion,
        configuration: { baseUrl: "https://example.invalid", allowPrivateAddresses: false, auth: { type: "NONE" } } }, workspaceId, signal);
      step("创建示例消息");
      const template = await client.createMessage({ name: prefix + " · 消息", providerId: provider.providerId, providerVersion: provider.implementationVersion,
        content: { method: "POST", path: selected.path, headers: { "Content-Type": "application/json" }, bodyTemplate: selected.body } }, workspaceId, signal);
      step("创建合成受众");
      const audience = await client.createAudience({ name: prefix + " · 受众", recipients: selected.recipients.map((item) => ({ itemId: item.itemId, fields: { ...item.fields } })) }, workspaceId, signal);
      step("创建任务");
      const job = await client.createJob({ name: prefix, accountId: account.id, messageId: template.id, audienceId: audience.id, enabled: true }, workspaceId, signal);
      step("仅提交模拟测试");
      const result = await client.createRun(job.id, { dryRun: true, reason: "quickstart-demo" }, key, workspaceId, signal);
      if (!result.dryRun) throw new Error("Service 返回非模拟运行");
      if (mounted.current) { setRun(result); setPhase("演练已提交"); }
    } catch (error) {
      if (!mounted.current) return;
      setMessage(error instanceof ApiError && [401, 403].includes(error.status)
        ? "没有操作权限，请确认当前 Workspace 及身份。已创建的资源不会自动删除。"
        : "演练未完成或提交结果未知。请按上方示例名称核对账号、消息、受众、任务与运行中心；不会自动重试。");
    }
  }

  const done = run && terminal.has(run.state);
  const passed = done && run.state === "SUCCEEDED" && run.counters.succeeded === 2 && run.counters.total === 2;
  return <section className="panel recent-panel" aria-label="三分钟安全演练">
    <PanelHeader title="三分钟安全演练" description="使用内置 HTTP 模板，不需要第三方账号，不使用真实收件人。" action={<a href={guideUrl} target="_blank" rel="noreferrer">快速上手指南 ↗</a>} />
    <label className="simple-field"><span>选择示例场景</span><select value={exampleId} disabled={attempted} onChange={(event) => setExampleId(event.currentTarget.value)}>
      {examples.map((item) => <option key={item.id} value={item.id}>{item.label}</option>)}</select></label>
    <details><summary>预览示例消息与合成受众</summary><pre className="wizard-content-preview">{JSON.stringify({ endpoint: "https://example.invalid" + selected.path, content: selected.body, recipients: selected.recipients }, null, 2)}</pre></details>
    <p className="api-description">点击后，在当前 Workspace 保存带“仅演练”前缀的账号、消息、名单及任务，并仅执行 Dry Run。不创建调度、不发起正式发送或远端连接测试；示例使用保留的无效域名。资源将保留，供查看或手动归档。</p>
    {!connected ? <p className="api-description">请先连接 Service，再开始演练。</p> : !canWrite ? <p className="api-description">需要 Workspace 操作员或管理员权限。</p> : !provider ? <p className="api-description">演练需要受支持的 HTTP Provider 0.1.0。</p> : null}
    <div className="form-actions"><Button variant="primary" disabled={!connected || !canWrite || !provider || attempted || !globalThis.crypto?.getRandomValues} onClick={() => void start()}>创建示例并仅演练</Button><Button onClick={onOpenRuns}>查看运行中心</Button></div>
    {attempted ? <p aria-live="polite">{name} · {phase}</p> : null}
    {run ? <div role="status"><Badge tone={passed ? "success" : done ? "warning" : "info"}>{passed ? "安全演练通过" : done ? "演练未通过" : "演练运行中"}</Badge><p>成功 {run.counters.succeeded}/{run.counters.total}；模拟验证成功不等于真实端到端送达。</p></div> : null}
    {message ? <p className="inline-error" role="alert">{message}</p> : null}
  </section>;
}
