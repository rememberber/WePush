import { useCallback, useEffect, useState } from "react";
import { ApiError, type IssuedApiToken, type WePushClient } from "@wepush-next/api-client";
import { Badge, Button } from "@wepush-next/ui";
import { canManageWorkspace, createWorkspace, detailedTokens, renameWorkspace, type AdminSession,
  type AdminToken, type AdminWorkspace, type WorkspaceRole } from "./admin-api";
import "./admin-management.css";

interface AdminManagementProps {
  client: WePushClient;
  session?: AdminSession;
  workspaceId: string;
  onWorkspaceChange: (workspaceId: string) => void;
  onChanged: () => void;
}

function dateDisplay(value?: string | null): string {
  if (!value) return "—";
  const parsed = new Date(value);
  return Number.isNaN(parsed.getTime()) ? "—" : parsed.toLocaleString();
}

function errorMessage(error: unknown, fallback: string): string {
  if (error instanceof ApiError) {
    if (error.status === 401) return "API Token 已失效或尚未配置，请重新认证。";
    if (error.status === 403) return "当前身份没有此操作权限。";
    if (error.status === 404) return "资源不存在或当前 Service 版本不支持此操作，请刷新。";
    if (error.status === 409) return "资源已被其他操作更新，请刷新后重试。";
    if (error.status === 400) return "提交的名称、角色或有效期无效，请检查填写内容。";
  }
  return fallback + (error instanceof ApiError ? ` (HTTP ${error.status})` : "。请检查 Service 连接。");
}

function RoleBadge({ role }: { role?: WorkspaceRole }) {
  return <Badge tone={role === "ADMIN" ? "info" : "neutral"}>{role ?? "未提供角色"}</Badge>;
}

export function AdminManagementPanel(props: AdminManagementProps) {
  const { session, workspaceId } = props;
  const scope = session ? `${session.principalId}:${session.tokenId ?? "local"}:${workspaceId}` : "disconnected";
  return <>
    <WorkspaceManagement key={session?.principalId ?? "disconnected"} {...props} />
    {canManageWorkspace(session, workspaceId) ?
      <TokenManagement key={scope} client={props.client} workspaceId={workspaceId}
        currentTokenId={session?.tokenId} onChanged={props.onChanged} /> :
      <section className="panel recent-panel admin-management" aria-labelledby="admin-token-title">
        <header className="panel-header"><div><h3 id="admin-token-title">API Tokens</h3>
          <p>{session ? "仅当前 Workspace 管理员可签发、查看和撤销 API Token。" : "认证并连接 Service 后可管理 API Token。"}</p></div></header>
      </section>}
  </>;
}

function WorkspaceManagement({ client, session, workspaceId, onWorkspaceChange, onChanged }: AdminManagementProps) {
  const [newName, setNewName] = useState("");
  const [editing, setEditing] = useState<{ id: string; name: string; version: number }>();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string>();
  const [notice, setNotice] = useState<string>();
  async function create() {
    if (busy || !session?.systemAdministrator || !newName.trim()) return;
    setBusy(true); setError(undefined); setNotice(undefined);
    try {
      const created = await createWorkspace(client, newName.trim());
      setNewName(""); setNotice("Workspace 已创建。");
      onWorkspaceChange(created.id);
      onChanged();
    } catch (failure) { setError(errorMessage(failure, "创建 Workspace 失败")); }
    finally { setBusy(false); }
  }
  async function rename() {
    if (!editing || busy || !editing.name.trim() || !canManageWorkspace(session, editing.id)) return;
    setBusy(true); setError(undefined); setNotice(undefined);
    try {
      await renameWorkspace(client, editing.id, editing.name.trim(), editing.version);
      setEditing(undefined); setNotice("Workspace 名称已更新。");
      onChanged();
    } catch (failure) {
      setError(errorMessage(failure, "重命名 Workspace 失败"));
      if (failure instanceof ApiError && failure.status === 409) { setEditing(undefined); onChanged(); }
    } finally { setBusy(false); }
  }
  function beginRename(workspace: AdminWorkspace) {
    setEditing({ id: workspace.id, name: workspace.name, version: workspace.version });
    setError(undefined); setNotice(undefined);
  }

  return <section className="panel recent-panel admin-management" aria-labelledby="admin-workspace-title">
    <header className="panel-header"><div><h3 id="admin-workspace-title">Workspace 管理</h3>
      <p>切换、创建或重命名可访问的 Workspace；隔离已有账号、消息和运行数据。</p></div>
      {session && <Button variant="ghost" onClick={onChanged} disabled={busy}>刷新</Button>}
    </header>
    {!session ? <p className="admin-empty">认证并连接 Service 后显示可访问的 Workspace。</p> : <>
      <p className="admin-caption">当前身份：{session.systemAdministrator ? "系统管理员" : "Workspace 成员"}
        {!session.securityEnabled && !session.legacy ? "（本机独立模式，未启用 API 认证）" : ""}
        {session.legacy ? " · 旧版 Service 兼容模式" : ""}</p>
      {session.workspaces.length === 0 ? <p className="admin-empty">当前身份没有可访问的 Workspace。</p> : null}
      <ul className="admin-list">
        {session.workspaces.map((workspace) => <li key={workspace.id} className="admin-row">
          <div className="admin-meta"><strong>{workspace.name}</strong><small>{workspace.id}</small>
            <div className="admin-badges"><RoleBadge role={workspace.role} />
              <Badge tone={workspace.status === "ACTIVE" ? "success" : "neutral"}>{workspace.status}</Badge>
              {workspace.id === workspaceId && <Badge tone="info">当前</Badge>}</div>
          </div>
          {editing?.id === workspace.id ? <form className="admin-inline-form" onSubmit={(event) => { event.preventDefault(); void rename(); }}>
            <label className="simple-field">Workspace 新名称<input maxLength={120} value={editing.name}
              onChange={(event) => setEditing({ ...editing, name: event.target.value })} required disabled={busy}/></label>
            <div className="admin-actions"><Button type="submit" variant="primary" disabled={busy || !editing.name.trim() || editing.name.trim() === workspace.name}>保存名称</Button>
              <Button disabled={busy} onClick={() => setEditing(undefined)}>取消</Button></div>
          </form> : <div className="admin-actions">
            {workspace.id !== workspaceId && <Button onClick={() => onWorkspaceChange(workspace.id)} disabled={busy}
              aria-label={`切换到 Workspace ${workspace.name}`}>切换</Button>}
            {!session.legacy && canManageWorkspace(session, workspace.id) &&
              <Button variant="ghost" disabled={busy} onClick={() => beginRename(workspace)}
                aria-label={`重命名 Workspace ${workspace.name}`}>重命名</Button>}
          </div>}
        </li>)}
      </ul>
      {session.systemAdministrator ? <form className="admin-inline-form" onSubmit={(event) => { event.preventDefault(); void create(); }}>
        <label className="simple-field">新 Workspace 名称<input maxLength={120} value={newName}
          onChange={(event) => setNewName(event.target.value)} required disabled={busy} placeholder="例如：测试环境" /></label>
        <Button type="submit" variant="primary" disabled={busy || !newName.trim()}>创建 Workspace</Button>
      </form> : <p className="admin-caption">创建 Workspace 需要系统管理员身份。</p>}
      <p className="admin-caption">独立 Workspace 保留原数据，不提供直接删除、停用或合并，避免破坏正在运行的任务。</p>
    </>}
    {error && <p className="inline-error" role="alert">{error}</p>}
    {notice && <p className="admin-notice" aria-live="polite">{notice}</p>}
  </section>;
}

function TokenManagement({ client, workspaceId, currentTokenId, onChanged }: {
  client: WePushClient;
  workspaceId: string;
  currentTokenId?: string | null;
  onChanged: () => void;
}) {
  const [tokens, setTokens] = useState<AdminToken[]>([]);
  const [loading, setLoading] = useState(true);
  const [name, setName] = useState("");
  const [role, setRole] = useState<WorkspaceRole>("OPERATOR");
  const [days, setDays] = useState("30");
  const [issued, setIssued] = useState<IssuedApiToken>();
  const [copied, setCopied] = useState(false);
  const [confirmId, setConfirmId] = useState<string>();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string>();
  const [notice, setNotice] = useState<string>();
  const load = useCallback(async (signal?: AbortSignal) => {
    setLoading(true);
    try {
      const list = await detailedTokens(client, workspaceId, signal);
      if (!signal?.aborted) setTokens(list);
    } catch (failure) {
      if (!signal?.aborted) { setTokens([]); setError(errorMessage(failure, "令牌列表读取失败")); }
    } finally { if (!signal?.aborted) setLoading(false); }
  }, [client, workspaceId]);
  useEffect(() => {
    const controller = new AbortController();
    void load(controller.signal);
    return () => controller.abort();
  }, [load]);
  const ttlValid = /^\d{1,3}$/.test(days) && Number(days) >= 1 && Number(days) <= 365;
  async function issue() {
    if (busy || !name.trim() || !ttlValid || issued) return;
    setBusy(true); setError(undefined); setNotice(undefined);
    try {
      const token = await client.createApiToken({ name: name.trim(), role, ttl: `P${Number(days)}D`, workspaceId });
      setIssued(token); setName(""); setCopied(false);
      await load();
      onChanged();
    } catch (failure) { setError(errorMessage(failure, "签发 API Token 失败")); }
    finally { setBusy(false); }
  }
  async function copyToken() {
    if (!issued) return;
    try { await navigator.clipboard.writeText(issued.token); setCopied(true); }
    catch { setCopied(false); setNotice("无法自动复制，请选中令牌文本手动复制。"); }
  }
  async function revoke(item: AdminToken) {
    if (busy || confirmId !== item.tokenId) return;
    setBusy(true); setError(undefined); setNotice(undefined);
    try {
      await client.revokeApiToken(item.tokenId, workspaceId);
      setConfirmId(undefined);
      if (issued?.tokenId === item.tokenId) { setIssued(undefined); setCopied(false); }
      setNotice(item.tokenId === currentTokenId ? "已撤销当前令牌，请使用其他有效 Token 重新认证。" : "API Token 已撤销。");
      // The active credential may now be invalid; never continue showing an obsolete list.
      if (item.tokenId === currentTokenId) setTokens([]);
      else await load();
      onChanged();
    } catch (failure) { setError(errorMessage(failure, "撤销 API Token 失败")); }
    finally { setBusy(false); }
  }

  return <section className="panel recent-panel admin-management" aria-labelledby="admin-token-title">
    <header className="panel-header"><div><h3 id="admin-token-title">API Tokens</h3>
      <p>管理当前 Workspace 的 API 凭据。明文仅在签发成功后展示一次，撤销后立即失效。</p></div>
      <Button variant="ghost" onClick={() => { setError(undefined); void load(); }} disabled={busy || loading}>刷新令牌</Button>
    </header>
    <form className="admin-token-form" onSubmit={(event) => { event.preventDefault(); void issue(); }}>
      <label className="simple-field">令牌名称<input required maxLength={120} value={name}
        onChange={(event) => setName(event.target.value)} disabled={busy || !!issued} placeholder="例如：自动化任务" /></label>
      <label className="simple-field">令牌角色<select value={role} onChange={(event) => setRole(event.target.value as WorkspaceRole)} disabled={busy || !!issued}>
        <option value="VIEWER">VIEWER · 只读</option><option value="OPERATOR">OPERATOR · 操作员</option><option value="ADMIN">ADMIN · Workspace 管理员</option></select></label>
      <label className="simple-field">有效期（天）<input type="number" min={1} max={365} step={1} required value={days}
        onChange={(event) => setDays(event.target.value)} disabled={busy || !!issued}/></label>
      <Button variant="primary" type="submit" disabled={busy || !!issued || !name.trim() || !ttlValid}>签发 API Token</Button>
    </form>
    {issued && <div className="one-time-secret">
      <strong>请立即保存令牌（只显示一次）</strong>
      <p>角色 {issued.role}，过期时间 {dateDisplay(issued.expiresAt)}。关闭后无法再次查看明文。</p>
      <code aria-label="新签发的 API Token">{issued.token}</code>
      <div className="admin-actions"><Button onClick={() => void copyToken()}>{copied ? "已复制" : "复制令牌"}</Button>
      <Button onClick={() => { setIssued(undefined); setCopied(false); setNotice(undefined); }}>关闭明文</Button></div>
    </div>}
    {loading && <p className="admin-caption" aria-live="polite">正在读取令牌列表…</p>}
    {!loading && tokens.length === 0 && !error && <p className="admin-empty">当前 Workspace 尚未签发 API Token。</p>}
    <ul className="admin-list">
      {tokens.map((item) => {
        const expired = new Date(item.expiresAt).getTime() <= Date.now();
        const current = item.tokenId === currentTokenId;
        return <li key={item.tokenId} className="admin-row">
          <div className="admin-meta"><strong>{item.name}</strong><small>过期：{dateDisplay(item.expiresAt)} · 最近使用：{dateDisplay(item.lastUsedAt)}</small>
            <small>{item.tokenId}</small>
            <div className="admin-badges"><RoleBadge role={item.role} />
              <Badge tone={item.revokedAt ? "danger" : expired ? "warning" : "success"}>{item.revokedAt ? "已撤销" : expired ? "已过期" : "有效"}</Badge>
              {current && <Badge tone="info">当前使用</Badge>}
            </div></div>
          {confirmId === item.tokenId ? <div className="admin-confirm" role="group" aria-label={`确认撤销令牌 ${item.name}`}>
            <p>{current ? "这是当前用于连接 Service 的令牌。撤销后必须用其他有效令牌重新认证。" : "撤销后此令牌立即失效，操作不可撤销。"}</p>
            <div className="admin-actions"><Button variant="danger" disabled={busy} onClick={() => void revoke(item)}>确认撤销</Button>
              <Button disabled={busy} onClick={() => setConfirmId(undefined)}>取消</Button></div>
          </div> : !item.revokedAt && <Button variant="danger" disabled={busy} onClick={() => { setConfirmId(item.tokenId); setError(undefined); setNotice(undefined); }}
            aria-label={`撤销令牌 ${item.name}`}>撤销</Button>}
        </li>;
      })}
    </ul>
    {error && <p className="inline-error" role="alert">{error}</p>}
    {notice && <p className="admin-notice" aria-live="polite">{notice}</p>}
  </section>;
}
