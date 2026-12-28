import { useCallback, useEffect, useState } from "react";
import { type AuditEvent, type WorkspacePolicy, ApiError, WePushClient } from "@wepush-next/api-client";
import { Badge, Button, Spinner } from "@wepush-next/ui";
import { AiIntegrationPanel } from "./ai-integration";
import { sessionInfo, type AdminSession } from "./admin-api";
import { AdminManagementPanel } from "./admin-management";
import { SecretSetupPanel } from "./secret-setup";
import { PortableLifecyclePanel } from "./portable-lifecycle";
import { ProductUpdatePanel, type ProductUpdates } from "./updates";
import { ConnectionPanel } from "./connection-panel";
import { LocalServiceSetup } from "./local-service-setup";
import { PanelHeader, formatBytes, downloadBlob } from "./feature-shared";

export function SettingsPage({ client, workspaceId, onServiceChanged, onCredentialsChanged = onServiceChanged, onBeforeScopeChange = () => true, updates, session, onWorkspaceChange, isLocalConnection = true }: { client: WePushClient; workspaceId: string; onServiceChanged: () => void; onCredentialsChanged?: () => void; onBeforeScopeChange?: () => boolean; updates: ProductUpdates; isLocalConnection?: boolean; session?: AdminSession; onWorkspaceChange: (id: string) => void }) {
  const [token, setToken] = useState(() => { try { return sessionStorage.getItem("wepush.apiToken") ?? ""; } catch { return ""; } });
  const [tokenBusy, setTokenBusy] = useState(false);
  const [tokenStatus, setTokenStatus] = useState<string>();
  const [audits, setAudits] = useState<AuditEvent[]>([]);
  const [enrollment, setEnrollment] = useState<string>();
  const [error, setError] = useState<string>();
  const [auditSearch, setAuditSearch] = useState("");
  const [auditStatus, setAuditStatus] = useState("");
  const [auditCursor, setAuditCursor] = useState<string>();
  const [policy, setPolicy] = useState<WorkspacePolicy>();
  const [policyBusy, setPolicyBusy] = useState(false);
  const [systemOperationBusy, setSystemOperationBusy] = useState(false);
  const desktop = window.wepushDesktop;
  const canAdmin = Boolean(session && (session.systemAdministrator || session.workspaces.some((item) => item.id === workspaceId && item.role === "ADMIN")));

  const load = useCallback(async () => {
    if (!canAdmin) { setAudits([]); setPolicy(undefined); setEnrollment(undefined); setError(undefined); return; }
    try {
      const [nextAudits, nextPolicy] = await Promise.all([
        client.auditEvents(50, workspaceId), client.workspacePolicy(workspaceId),
      ]);
      setAudits(nextAudits); setPolicy(nextPolicy); setError(undefined);
    } catch (nextError) {
      setError(nextError instanceof Error ? nextError.message : "安全数据加载失败");
    }
  }, [client, workspaceId, canAdmin]);
  useEffect(() => { void load(); }, [load]);
  useEffect(() => {
    if (!desktop || desktop.connection) return;
    let active = true;
    void desktop.token.load().then((saved) => {
      if (!active) return;
      setToken(saved);
    }).catch((nextError: unknown) => {
      if (active) setError(nextError instanceof Error ? nextError.message : "Desktop 本机状态读取失败");
    });
    return () => { active = false; };
  }, [client, desktop]);

  async function saveToken() {
    if (tokenBusy || !onBeforeScopeChange()) return;
    setTokenBusy(true); setTokenStatus(undefined); setError(undefined);
    try {
      // Verify on a temporary client before modifying the existing credential
      // or mutating the active client's auth state. Never send to another origin.
      const candidate = new WePushClient(client.baseUrl, token.trim());
      const signal = AbortSignal.timeout(8_000);
      await candidate.systemInfo(signal);
      await sessionInfo(candidate, signal).catch(async (failure: unknown) => {
        if (!(failure instanceof ApiError) || failure.status !== 404) throw failure;
        await candidate.workspaces(signal);
      });
      if (desktop) await desktop.token.save(token.trim());
      else sessionStorage.setItem("wepush.apiToken", token.trim());
      client.setToken(token.trim());
      setTokenStatus("凭证验证成功");
      onCredentialsChanged();
    } catch (nextError) { setError(nextError instanceof Error ? nextError.message : "Token 验证或保存失败，原身份保持不变"); }
    finally { setTokenBusy(false); }
  }

  async function clearToken() {
    if (tokenBusy || !onBeforeScopeChange()) return;
    setTokenBusy(true); setTokenStatus(undefined);
    try {
      if (desktop) await desktop.token.clear();
      else sessionStorage.removeItem("wepush.apiToken");
      client.setToken(""); setToken("");
      onCredentialsChanged();
    } catch (nextError) { setError(nextError instanceof Error ? nextError.message : "Token 清除失败"); }
    finally { setTokenBusy(false); }
  }

  async function loadAudits(append = false) {
    try {
      const page = await client.auditPage({ name: auditSearch || undefined,
        status: auditStatus || undefined, cursor: append ? auditCursor : undefined }, workspaceId);
      setAudits((current) => append ? [...current, ...page.items] : page.items);
      setAuditCursor(page.page.nextCursor);
    } catch (nextError) { setError(nextError instanceof Error ? nextError.message : "审计加载失败"); }
  }

  async function createEnrollment() {
    if (!canAdmin) return;
    try { setEnrollment((await client.createAgentEnrollmentToken("Web UI enrollment", "PT15M", workspaceId)).token); }
    catch (nextError) { setError(nextError instanceof Error ? nextError.message : "注册令牌签发失败"); }
  }

  async function savePolicy() {
    if (!canAdmin || !policy) return;
    setPolicyBusy(true);
    try {
      setPolicy(await client.updateWorkspacePolicy({
        maxAgents: policy.maxAgents,
        maxConcurrentRuns: policy.maxConcurrentRuns,
        maxTotalConcurrency: policy.maxTotalConcurrency,
        artifactQuotaBytes: policy.artifactQuotaBytes,
        artifactRetentionSeconds: policy.artifactRetentionSeconds,
      }, workspaceId));
      setError(undefined);
    } catch (nextError) {
      setError(nextError instanceof Error ? nextError.message : "Workspace 资源策略保存失败");
    } finally { setPolicyBusy(false); }
  }

  async function createDiagnosticBundle() {
    setSystemOperationBusy(true);
    try {
      downloadBlob(await client.diagnosticBundle(), `wepush-next-diagnostics-${Date.now()}.zip`);
      setError(undefined);
    } catch (nextError) { setError(nextError instanceof Error ? nextError.message : "诊断包生成失败"); }
    finally { setSystemOperationBusy(false); }
  }

  return <div className="page settings-page">
    <section className="page-heading page-heading--compact"><div><p className="eyebrow">SECURITY & OPERATIONS</p><h2>设置</h2><p>管理本机 API 身份、Agent 注册和只追加审计日志。</p></div><Badge tone="info">Workspace RBAC</Badge></section>
    {error ? <div className="inline-error">{error}</div> : null}
    <nav className="settings-jump" aria-label="设置分类">
      {["连接与身份", "本机后端与备份", "工作区安全", "更新与诊断", "AI 集成"].map((name, index) =>
        index === 1 && !isLocalConnection ? null : <button className="text-button" key={name} onClick={() => document.getElementById("settings-group-" + index)?.scrollIntoView({ block: "start", behavior: "instant" })}>{name}</button>)}
    </nav>
    <h3 id="settings-group-0" className="settings-group-title">连接与身份</h3>
    {desktop?.connection ? <ConnectionPanel connection={desktop.connection} onChanged={onServiceChanged} onBeforeSwitch={onBeforeScopeChange} /> : null}
    <div className="dashboard-grid">
      {!desktop?.connection ? <section className="panel composer-panel compact-form"><PanelHeader title="当前 API Token" description={desktop ? "由操作系统原生安全存储加密保存" : "仅保存在当前浏览器标签页会话中，关闭后清除"} />
        <label className="simple-field"><span>Bearer Token</span><input type="password" value={token} onChange={(event) => setToken(event.target.value)} placeholder="wpu.… 或 bootstrap token" /></label>
        <div className="form-actions"><Button variant="primary" disabled={tokenBusy} onClick={() => void saveToken()}>{tokenBusy ? "验证中…" : "保存并验证"}</Button><Button disabled={tokenBusy} onClick={() => void clearToken()}>清除</Button></div>
        {tokenStatus ? <p className="inline-success" role="status">{tokenStatus}</p> : null}
      </section> : null}
      {canAdmin ? <section className="panel composer-panel compact-form"><PanelHeader title="Agent Enrollment" description="一次性、短时有效，完成注册后自动失效" />
        <Button variant="primary" onClick={() => void createEnrollment()}>生成 15 分钟注册令牌</Button>
        {enrollment ? <div className="one-time-secret"><strong>只显示一次</strong><code>{enrollment}</code></div> : null}
      </section> : null}
    </div>
    {isLocalConnection ? <>
      <h3 id="settings-group-1" className="settings-group-title">本机后端与备份</h3>
      <LocalServiceSetup onChanged={() => { onServiceChanged(); void load(); }} />
      <PortableLifecyclePanel onChanged={() => { onServiceChanged(); void load(); }} />
    </> : <p className="api-description">此连接不管理本机便携式后端；远程 Service 的启动、停止、备份和升级由其管理员独立处理。</p>}
    <h3 id="settings-group-2" className="settings-group-title">工作区安全</h3>
    {canAdmin ? <section className="panel recent-panel workspace-policy-panel">
      <PanelHeader title="Workspace 资源治理" description="0 表示不限制；新 Run、Agent 注册与 Artifact 计划会在事务内强制执行。"
        action={policy ? <Badge tone="info">v{policy.version}</Badge> : undefined} />
      {policy ? <>
        <div className="policy-form-grid">
          <label className="simple-field"><span>Agent 数量上限</span><input type="number" min="0"
            value={policy.maxAgents} onChange={(event) => setPolicy({ ...policy, maxAgents: Number(event.target.value) })} /></label>
          <label className="simple-field"><span>并发 Run 上限</span><input type="number" min="0"
            value={policy.maxConcurrentRuns} onChange={(event) => setPolicy({ ...policy, maxConcurrentRuns: Number(event.target.value) })} /></label>
          <label className="simple-field"><span>总发送并发上限</span><input type="number" min="0"
            value={policy.maxTotalConcurrency} onChange={(event) => setPolicy({ ...policy, maxTotalConcurrency: Number(event.target.value) })} /></label>
          <label className="simple-field"><span>Artifact 配额（bytes）</span><input type="number" min="0"
            value={policy.artifactQuotaBytes} onChange={(event) => setPolicy({ ...policy, artifactQuotaBytes: Number(event.target.value) })} /></label>
          <label className="simple-field"><span>Artifact 保留期（秒）</span><input type="number" min="300"
            value={policy.artifactRetentionSeconds} onChange={(event) => setPolicy({ ...policy, artifactRetentionSeconds: Number(event.target.value) })} /></label>
        </div>
        <p className="policy-usage" aria-live="polite">当前使用：{policy.usedAgents} Agents · {policy.activeRuns} Runs · 并发 {policy.usedConcurrency} · Artifact {formatBytes(policy.usedArtifactBytes)}</p>
        <div className="form-actions"><Button variant="primary" disabled={policyBusy} onClick={() => void savePolicy()}>{policyBusy ? "保存中…" : "保存资源策略"}</Button></div>
      </> : <div className="loading-row"><Spinner />加载 Workspace 策略…</div>}
    </section> : null}
    {canAdmin ? <section className="panel recent-panel"><SecretSetupPanel client={client} workspaceId={workspaceId} /></section> : null}
    <AdminManagementPanel key={workspaceId} client={client} session={session} workspaceId={workspaceId} onWorkspaceChange={onWorkspaceChange} onChanged={onServiceChanged} />
    {canAdmin ? <section className="panel recent-panel"><PanelHeader title="Audit Events" description="游标分页的工作区访问和变更记录" />
      <div className="list-toolbar"><input placeholder="Actor / action / resource" value={auditSearch} onChange={(event) => setAuditSearch(event.target.value)} /><select value={auditStatus} onChange={(event) => setAuditStatus(event.target.value)}><option value="">全部结果</option><option>SUCCESS</option><option>FAILURE</option><option>DENIED</option></select><Button variant="ghost" onClick={() => void loadAudits()}>筛选</Button></div>
      <div className="audit-list">{audits.map((item) => <article key={item.id}><Badge tone={item.result === "SUCCESS" ? "success" : item.result === "DENIED" ? "danger" : "neutral"}>{item.result}</Badge><div><strong>{item.action}</strong><small>{item.actorId} · {new Date(item.occurredAt).toLocaleString()}</small></div></article>)}</div>
      {auditCursor ? <div className="load-more-row"><Button variant="ghost" onClick={() => void loadAudits(true)}>加载更多审计</Button></div> : null}
    </section> : null}
    <h3 id="settings-group-3" className="settings-group-title">更新与诊断</h3>
    <section className="panel recent-panel">
      <PanelHeader title="版本更新" description="仅检查 WePush Next 稳定版。自动检查需启用，不上传遥测。" />
      <ProductUpdatePanel updates={updates} />
      <div className="form-actions operations-actions">
        <Button disabled={systemOperationBusy} onClick={() => void createDiagnosticBundle()}>下载脱敏诊断包</Button>
      </div>
    </section>
    <section className="panel recent-panel">
      <PanelHeader title="帮助与反馈" description="先查看指南或排查连接；只有你主动打开链接并提交才会向 GitHub 发送反馈。" />
      <p>提供产品版本、操作系统、复现步骤、预期和实际表现。请先检查诊断包并删除账号、密钥、收件人列表、消息内容等敏感数据，不要直接上传完整日志。</p>
      <div className="form-actions">
        <a href="https://github.com/rememberber/WePush/blob/master/next/docs/user-guide.md" target="_blank" rel="noreferrer">用户指南 ↗</a>
        <a href="https://github.com/rememberber/WePush/issues/new?title=Next%20%E5%8F%8D%E9%A6%88&body=%E7%89%88%E6%9C%AC%EF%BC%9A%0A%E7%B3%BB%E7%BB%9F%EF%BC%9A%0A%E5%A4%8D%E7%8E%B0%E6%AD%A5%E9%AA%A4%EF%BC%9A%0A%E9%A2%84%E6%9C%9F%2F%E5%AE%9E%E9%99%85%EF%BC%9A" target="_blank" rel="noreferrer">打开 GitHub 反馈草稿 ↗</a>
      </div>
    </section>
    <h3 id="settings-group-4" className="settings-group-title">AI 集成</h3>
    <AiIntegrationPanel serviceUrl={client.baseUrl} workspaceId={workspaceId} desktop={isLocalConnection ? desktop?.ai : undefined} />
  </div>;
}
