import { useCallback, useEffect, useState } from "react";
import { type Account, WePushClient } from "@wepush-next/api-client";
import { Badge, Button, EmptyState, Spinner } from "@wepush-next/ui";
import { type PageId } from "./navigation";
import { Icon } from "./feature-shared";

export function AccountsPage({ client, workspaceId, onNavigate }: { client: WePushClient; workspaceId: string; onNavigate: (page: PageId) => void }) {
  const [accounts, setAccounts] = useState<Account[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string>();
  const [search, setSearch] = useState("");
  const [nextCursor, setNextCursor] = useState<string>();
  const [action, setAction] = useState<string>();

  const load = useCallback(async (append = false) => {
    setLoading(true);
    try {
      const page = await client.accountPage({ name: search || undefined, cursor: append ? nextCursor : undefined }, workspaceId);
      setAccounts((current) => append ? [...current, ...page.items] : page.items);
      setNextCursor(page.page.nextCursor);
      setError(undefined);
    } catch (nextError) {
      setError(nextError instanceof Error ? nextError.message : "账号加载失败");
    } finally {
      setLoading(false);
    }
  }, [client, nextCursor, search, workspaceId]);

  useEffect(() => { void load(); }, [client, workspaceId]);

  async function mutate(account: Account, kind: "test" | "circuit" | "edit" | "enable" | "disable" | "archive") {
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
    <div className="page resource-page">
      <section className="page-heading page-heading--compact">
        <div><p className="eyebrow">CHANNEL CONFIGURATION</p><h2>账号</h2><p>Provider 连接配置归属当前工作区，敏感值仅保存 Secret 引用。</p></div>
        <Button variant="primary" onClick={() => onNavigate("providers")}>＋ 新建账号</Button>
      </section>
      <section className="panel resource-table-panel">
        <div className="list-toolbar"><strong>全部账号</strong><Badge>{accounts.length}</Badge><input placeholder="按名称筛选" value={search} onChange={(event) => setSearch(event.target.value)} /><Button variant="ghost" onClick={() => void load()}>筛选</Button></div>
        {loading ? <div className="loading-row"><Spinner />正在读取账号…</div> : null}
        {error ? <div className="inline-error">{error}</div> : null}
        {!loading && !error && accounts.length === 0 ? <EmptyState icon={<Icon name="key" />} title="还没有账号" description="从 Provider 页面打开动态 Schema 表单，保存第一个渠道账号。" action={<Button onClick={() => onNavigate("providers")}>配置 Provider</Button>} /> : null}
        {accounts.length ? <div className="resource-table">
          <div className="resource-row resource-row--header"><span>名称</span><span>Provider</span><span>状态</span><span>操作</span></div>
          {accounts.map((account) => <div className="resource-row" key={account.id}>
            <span><strong>{account.name}</strong><small>{account.id}</small></span>
            <span>{account.providerId}<small>v{account.providerVersion}</small></span>
            <span><Badge tone="success">{account.status}</Badge></span>
            <span className="heading-actions"><Button variant="ghost" disabled={action === account.id} onClick={() => void mutate(account, "test")}>测试</Button><Button variant="ghost" disabled={action === account.id} onClick={() => void mutate(account, "circuit")}>认证熔断</Button><Button variant="ghost" onClick={() => void mutate(account, "edit")}>编辑</Button>{account.status === "ACTIVE" ? <Button variant="ghost" onClick={() => void mutate(account, "disable")}>停用</Button> : account.status === "DISABLED" ? <Button variant="ghost" onClick={() => void mutate(account, "enable")}>启用</Button> : null}{account.status !== "ARCHIVED" ? <Button variant="ghost" onClick={() => void mutate(account, "archive")}>归档</Button> : null}</span>
          </div>)}
        </div> : null}
        {nextCursor ? <div className="load-more-row"><Button variant="ghost" onClick={() => void load(true)}>加载更多</Button></div> : null}
      </section>
    </div>
  );
}
