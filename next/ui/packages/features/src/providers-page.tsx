import { useEffect, useState } from "react";
import { type Account, type ProviderSummary, WePushClient } from "@wepush-next/api-client";
import { defaultsForSchema, SchemaForm, validateSchema, type JsonSchema } from "@wepush-next/schema-renderer";
import { Badge, Button, EmptyState, Spinner } from "@wepush-next/ui";
import { SecretSetupPanel } from "./secret-setup";
import { type DesktopCommandResult } from "./desktop-bridge";
import { PanelHeader, Icon } from "./feature-shared";

export function ProvidersPage({ client, workspaceId, providers, loading, canManageSecrets, canWrite = true, isLocalConnection = true }: { client: WePushClient; workspaceId: string; providers: ProviderSummary[]; loading: boolean; canManageSecrets: boolean; canWrite?: boolean; isLocalConnection?: boolean }) {
  const [selectedId, setSelectedId] = useState<string>();
  const selected = providers.find((provider) => provider.providerId === selectedId) ?? providers[0];
  const [schema, setSchema] = useState<JsonSchema>();
  const [formValue, setFormValue] = useState<Record<string, unknown>>({});
  const [schemaError, setSchemaError] = useState<string>();
  const [accountName, setAccountName] = useState("Local HTTP");
  const [saving, setSaving] = useState(false);
  const [savedAccount, setSavedAccount] = useState<Account>();
  const [pluginName, setPluginName] = useState<string>();
  const [pluginResult, setPluginResult] = useState<DesktopCommandResult>();
  const [pluginBusy, setPluginBusy] = useState(false);
  const desktopPlugins = isLocalConnection ? window.wepushDesktop?.plugins : undefined;

  useEffect(() => {
    if (!selected) return;
    setSelectedId(selected.providerId);
    setSchema(undefined); setSchemaError(undefined); setSavedAccount(undefined);
    const controller = new AbortController();
    void client.providerSchema(selected.links.accountSchema, controller.signal)
      .then((document) => {
        const nextSchema = document as JsonSchema;
        setSchema(nextSchema);
        setFormValue(defaultsForSchema(nextSchema));
        setAccountName(selected.displayName);
        setSavedAccount(undefined);
        setSchemaError(undefined);
      })
      .catch((error: unknown) => {
        if (error instanceof DOMException && error.name === "AbortError") return;
        setSchemaError(error instanceof Error ? error.message : "Schema 加载失败");
      });
    return () => controller.abort();
  }, [client, selected]);

  async function saveAccount() {
    if (!canWrite || !selected || !schema || saving || !accountName.trim() || validateSchema(schema, formValue).length) return;
    setSaving(true);
    setSchemaError(undefined);
    try {
      const account = await client.createAccount({
        name: accountName,
        providerId: selected.providerId,
        providerVersion: selected.implementationVersion,
        configuration: formValue,
      }, workspaceId);
      setSavedAccount(account);
    } catch (error) {
      setSchemaError(error instanceof Error ? error.message : "账号保存失败");
    } finally {
      setSaving(false);
    }
  }

  async function stagePlugin() {
    if (!canWrite || !canManageSecrets || !desktopPlugins) return;
    setPluginBusy(true);
    try {
      const result = await desktopPlugins.selectAndStage();
      setPluginResult(result);
      if (result.ok && result.name) setPluginName(result.name);
    } catch (error) {
      setPluginResult({ ok: false, message: error instanceof Error ? error.message : "插件校验失败", output: "" });
    } finally { setPluginBusy(false); }
  }

  async function changePlugin(action: "activate" | "rollback") {
    if (!canWrite || !canManageSecrets || !desktopPlugins || !pluginName) return;
    setPluginBusy(true);
    try {
      setPluginResult(await desktopPlugins[action](pluginName));
    } catch (error) {
      setPluginResult({ ok: false, message: error instanceof Error ? error.message : "插件操作失败", output: "" });
    } finally { setPluginBusy(false); }
  }

  return (
    <div className="page">
      <section className="page-heading page-heading--compact">
        <div><p className="eyebrow">EXTENSIBILITY</p><h2>Providers</h2><p>发现消息能力，并通过 Provider Schema 可视化配置连接。</p></div>
        <Button variant="primary" disabled={!canWrite || !canManageSecrets || !desktopPlugins || pluginBusy} onClick={() => void stagePlugin()}>
          {pluginBusy ? "处理中…" : "＋ 本地安装 Provider"}
        </Button>
      </section>
      <div className="split-layout">
        <section className="panel provider-list-panel">
          <div className="list-toolbar"><strong>已发现</strong><Badge>{providers.length}</Badge></div>
          {loading ? <div className="loading-row"><Spinner />正在发现 Provider…</div> : null}
          {!loading && providers.length === 0 ? <EmptyState icon={<Icon name="plug" />} title="没有 Provider" description="把签名后的 Provider 插件放入版本目录后重启 Service。" /> : null}
          {providers.map((provider) => (
            <button
              type="button"
              key={`${provider.providerId}:${provider.implementationVersion}`}
              className={selected?.providerId === provider.providerId ? "provider-list-item provider-list-item--active" : "provider-list-item"}
              onClick={() => setSelectedId(provider.providerId)}
            >
              <span className="provider-logo">{provider.displayName.slice(0, 1)}</span>
              <span><strong>{provider.displayName}</strong><small>{provider.providerId} · v{provider.implementationVersion}</small></span>
              <span className="provider-check">✓</span>
            </button>
          ))}
        </section>
        <section className="panel provider-config-panel">
          {selected ? (
            <>
              <div className="provider-title-row">
                <div className="provider-logo provider-logo--large">{selected.displayName.slice(0, 1)}</div>
                <div><h3>{selected.displayName}</h3><p>{selected.providerId} · v{selected.implementationVersion}</p></div>
                <Badge tone="success">Ready</Badge>
              </div>
              <div className="capability-row">
                {selected.capabilities.map((capability) => <Badge key={capability}>{capability}</Badge>)}
                <span>最大并发 {selected.maximumConcurrency}</span>
              </div>
              <div className="section-divider" />
              <div className="form-heading"><div><h3>连接配置</h3><p>字段来自当前 Provider 的 Account Schema。</p></div><Badge tone="info">Dynamic Schema</Badge></div>
              <fieldset disabled={!canWrite} className="readonly-form"><label className="simple-field"><span>账号名称</span><input value={accountName} onChange={(event) => setAccountName(event.target.value)} /></label>
              {schemaError ? <div className="inline-error">{schemaError}</div> : null}
              {savedAccount ? <div className="inline-success">账号 {savedAccount.name} 已保存，可以继续创建消息和受众。</div> : null}
              {!schema && !schemaError ? <div className="loading-row"><Spinner />正在加载配置 Schema…</div> : null}
              {canManageSecrets ? <SecretSetupPanel client={client} workspaceId={workspaceId} /> : <p className="api-description">密钥请由工作区管理员准备，再填写 SecretRef。</p>}
              {schema ? <SchemaForm schema={schema} value={formValue} onChange={setFormValue} /> : null}
              <div className="form-actions"><Button disabled={!canWrite || !savedAccount} onClick={() => savedAccount && void client.testAccount(savedAccount.id, "PT10S", workspaceId).then((result) => window.alert(result.successful ? "连接成功" : result.diagnostic))}>测试已保存连接</Button><Button variant="primary" onClick={() => void saveAccount()} disabled={!canWrite || saving || !schema || !accountName.trim() || validateSchema(schema, formValue).length > 0}>{saving ? "保存中…" : "保存账号"}</Button></div></fieldset>
            </>
          ) : <EmptyState icon={<Icon name="plug" />} title="选择一个 Provider" description="发现 Provider 后即可查看并渲染其实时配置 Schema。" />}
        </section>
      </div>
      <section className="panel recent-panel">
        <PanelHeader title="签名 Provider 插件" description={desktopPlugins
          ? "选择本机 ZIP 后，Agent 会先校验清单、内容摘要和受信签名，再进入 Stage。"
          : "插件安装只在 Desktop 提供；浏览器不会获得本机文件或服务管理权限。"} />
        {pluginResult ? <div className={pluginResult.ok ? "inline-success" : "inline-error"}>{pluginResult.message}</div> : null}
        {pluginResult?.output ? <pre className="response-body"><code>{pluginResult.output}</code></pre> : null}
        <div className="form-actions">
          <Button disabled={!canWrite || !canManageSecrets || !desktopPlugins || pluginBusy} onClick={() => void stagePlugin()}>校验并 Stage</Button>
          <Button variant="primary" disabled={!canWrite || !canManageSecrets || !desktopPlugins || !pluginName || pluginBusy} onClick={() => void changePlugin("activate")}>Activate</Button>
          <Button disabled={!canWrite || !canManageSecrets || !desktopPlugins || !pluginName || pluginBusy} onClick={() => void changePlugin("rollback")}>Rollback</Button>
        </div>
        {pluginName ? <p className="api-description">当前操作目标：<code>{pluginName}</code></p> : null}
      </section>
    </div>
  );
}
