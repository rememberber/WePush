import { useCallback, useEffect, useRef, useState } from "react";
import { type Account, WePushClient } from "@wepush-next/api-client";
import { Badge, Button, EmptyState, Spinner } from "@wepush-next/ui";
import { type PageId } from "./navigation";
import { Icon } from "./feature-shared";
import "./p2-resource.css";

export function AccountsPage({ client, workspaceId, onNavigate, canWrite = true }: { client: WePushClient; workspaceId: string; onNavigate: (page: PageId) => void; canWrite?: boolean }) {
  const [accounts, setAccounts] = useState<Account[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string>();
  const [search, setSearch] = useState("");
  const [nextCursor, setNextCursor] = useState<string>();
  const [action, setAction] = useState<string>();
  const confirmedFilter = useRef("");
  const loadSequence = useRef(0);

  const load = useCallback(async (append = false, filter = confirmedFilter.current) => {
    const sequence = ++loadSequence.current;
    if (!append) confirmedFilter.current = filter.trim();
    setLoading(true);
    try {
      const page = await client.accountPage({ name: confirmedFilter.current || undefined, cursor: append ? nextCursor : undefined }, workspaceId);
      if (sequence !== loadSequence.current) return;
      setAccounts((current) => append ? [...current, ...page.items] : page.items);
      setNextCursor(page.page.nextCursor);
      setError(undefined);
    } catch (nextError) {
      if (sequence === loadSequence.current) setError(nextError instanceof Error ? nextError.message : "账号加载失败");
    } finally {
      if (sequence === loadSequence.current) setLoading(false);
    }
  }, [client, nextCursor, workspaceId]);

  useEffect(() => { confirmedFilter.current = ""; void load(); return () => { loadSequence.current++; }; }, [client, workspaceId]);

  async function mutate(account: Account, kind: "test" | "circuit" | "edit" | "enable" | "disable" | "archive") {
    if (!canWrite || action) return;
    if (kind === "archive" && !window.confirm(`确认归档账号「${account.name}」？`)) return;
    setAction(account.id); setError(undefined);
    try {
      if (kind === "test") {
        const result = await client.testAccount(account.id, "PT10S", workspaceId);
        window.alert(result.successful ? `连接成功（${result.latencyMillis} ms）` : `${result.code}: ${result.diagnostic}`);
      } else if (kind === "circuit") {
        const circuit = await client.authenticationCircuit(account.id, workspaceId);
        if (!circuit.failureRuns) window.alert("认证熔断器已关闭，没有累计失败 Run。");
        else if (window.confirm(`已累计 ${circuit.failureRuns} 个认证失败 Run${circuit.openUntil ? `，熔断至 ${new Date(circuit.openUntil).toLocaleString()}` : ""}。\n确认修复凭据后重置？`)) {
          await client.resetAuthenticationCircuit(account.id, workspaceId);
          window.alert("认证熔断器已重置。");
        }
      } else {
        const name = kind === "edit" ? window.prompt("账号名称", account.name) : undefined;
        if (kind === "edit" && !name) return;
        await client.updateAccount(account.id, { name: name ?? undefined,
          status: kind === "enable" ? "ACTIVE" : kind === "disable" ? "DISABLED"
            : kind === "archive" ? "ARCHIVED" : undefined }, workspaceId);
        await load();
      }
    } catch (nextError) { setError(nextError instanceof Error ? nextError.message : "账号操作失败"); }
    finally { setAction(undefined); }
  }

  return (
    <div className="page resource-page account-list-page">
      <section className="page-heading page-heading--compact">
        <div><p className="eyebrow">CHANNEL CONFIGURATION</p><h2>账号</h2><p>Provider 连接配置归属当前工作区，敏感值仅保存 Secret 引用。</p></div>
        {canWrite ? <Button variant="primary" onClick={() => onNavigate("providers")}>＋ 新建账号</Button> : <Badge tone="neutral">只读</Badge>}
      </section>
      <section className="panel resource-table-panel">
        <form className="list-toolbar" onSubmit={(event) => { event.preventDefault(); void load(false, search); }}><strong>全部账号</strong><Badge>{accounts.length}</Badge><input aria-label="按名称筛选" placeholder="按名称筛选" value={search} onChange={(event) => setSearch(event.target.value)} /><Button type="submit" variant="ghost" disabled={loading}>筛选</Button></form>
        {loading ? <div className="loading-row"><Spinner />正在读取账号…</div> : null}
        {error ? <div className="inline-error">{error}</div> : null}
        {!loading && !error && accounts.length === 0 ? <EmptyState icon={<Icon name="key" />} title={confirmedFilter.current ? "没有匹配的账号" : "还没有账号"} description={confirmedFilter.current ? "请调整名称筛选条件。" : canWrite ? "从 Provider 页面打开动态 Schema 表单，保存第一个渠道账号。" : "当前 Workspace 暂无账号；请联系具有写权限的操作员。"} action={canWrite && !confirmedFilter.current ? <Button onClick={() => onNavigate("providers")}>配置 Provider</Button> : undefined} /> : null}
        {accounts.length ? <div className="resource-table">
          <div className="resource-row resource-row--header"><span>名称</span><span>Provider</span><span>状态</span><span>{canWrite ? "操作" : "访问权限"}</span></div>
          {accounts.map((account) => <div className="resource-row" key={account.id}>
            <span data-label="名称"><strong title={account.name}>{account.name}</strong><small title={account.id}>{account.id}</small></span>
            <span data-label="Provider">{account.providerId}<small>v{account.providerVersion}</small></span>
            <span data-label="状态"><Badge tone={account.status === "ACTIVE" ? "success" : account.status === "DISABLED" ? "warning" : "neutral"}>{account.status === "ACTIVE" ? "已启用" : account.status === "DISABLED" ? "已停用" : account.status === "ARCHIVED" ? "已归档" : account.status}</Badge></span>
            <span data-label="操作" className="account-row-actions heading-actions">{canWrite ? <>
              <Button variant="ghost" disabled={Boolean(action) || account.status === "ARCHIVED"} onClick={() => void mutate(account, "test")}>测试</Button>
              <Button variant="ghost" disabled={Boolean(action) || account.status === "ARCHIVED"} onClick={() => void mutate(account, "edit")}>编辑</Button>
              <details className="account-more"><summary aria-label={`更多操作：${account.name}`}>更多 ▾</summary><div className="account-more-actions">
                <Button variant="ghost" disabled={Boolean(action) || account.status === "ARCHIVED"} onClick={() => void mutate(account, "circuit")}>认证熔断</Button>
                {account.status === "ACTIVE" ? <Button variant="ghost" disabled={Boolean(action)} onClick={() => void mutate(account, "disable")}>停用</Button> : account.status === "DISABLED" ? <Button variant="ghost" disabled={Boolean(action)} onClick={() => void mutate(account, "enable")}>启用</Button> : null}
                {account.status !== "ARCHIVED" ? <Button variant="ghost" disabled={Boolean(action)} onClick={() => void mutate(account, "archive")}>归档</Button> : null}
              </div></details>
            </> : <span>只读</span>}</span>
          </div>)}
        </div> : null}
        {nextCursor ? <div className="load-more-row"><Button variant="ghost" disabled={loading} onClick={() => void load(true)}>加载更多</Button></div> : null}
      </section>
    </div>
  );
}
