import { useCallback, useEffect, useState } from "react";
import { type Message, type ProviderSummary, WePushClient } from "@wepush-next/api-client";
import { defaultsForSchema, SchemaForm, validateSchema, type JsonSchema } from "@wepush-next/schema-renderer";
import { Badge, Button, EmptyState, Spinner } from "@wepush-next/ui";
import { TemplatePreview } from "./template-preview";
import { PanelHeader, shortId, Icon } from "./feature-shared";

export function MessagesPage({ client, workspaceId, providers, canWrite = true }: { client: WePushClient; workspaceId: string; providers: ProviderSummary[]; canWrite?: boolean }) {
  const [messages, setMessages] = useState<Message[]>([]);
  const [providerId, setProviderId] = useState<string>();
  const [schema, setSchema] = useState<JsonSchema>();
  const [content, setContent] = useState<Record<string, unknown>>({});
  const [name, setName] = useState("Welcome message");
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string>();
  const [editing, setEditing] = useState<Message>();
  const [revisions, setRevisions] = useState<import("@wepush-next/api-client").MessageRevision[]>([]);
  const [diff, setDiff] = useState<string[]>();
  const [nextCursor, setNextCursor] = useState<string>();
  const selected = editing
    ? providers.find((provider) => provider.providerId === editing.providerId && provider.implementationVersion === editing.providerVersion)
    : providers.find((provider) => provider.providerId === providerId) ?? providers[0];

  const load = useCallback(async (append = false) => {
    try {
      const page = await client.messagePage({ cursor: append ? nextCursor : undefined }, workspaceId);
      setMessages((current) => append ? [...current, ...page.items] : page.items);
      setNextCursor(page.page.nextCursor);
    } catch (nextError) {
      setError(nextError instanceof Error ? nextError.message : "消息加载失败");
    }
  }, [client, nextCursor, workspaceId]);

  useEffect(() => { void load(); }, [client, workspaceId]);
  useEffect(() => {
    if (!selected) return;
    setProviderId(selected.providerId);
    setSchema(undefined); setError(undefined);
    const controller = new AbortController();
    void client.providerSchema(selected.links.messageSchema, controller.signal)
      .then((document) => {
        const nextSchema = document as JsonSchema;
        setSchema(nextSchema);
        if (!editing || editing.providerId !== selected.providerId || editing.providerVersion !== selected.implementationVersion) {
          setContent(defaultsForSchema(nextSchema));
        }
        setError(undefined);
      })
      .catch((nextError: unknown) => {
        if (nextError instanceof DOMException && nextError.name === "AbortError") return;
        setError(nextError instanceof Error ? nextError.message : "消息 Schema 加载失败");
      });
    return () => controller.abort();
  }, [client, selected]);

  async function createMessage() {
    if (!canWrite || !selected || !schema || saving || !name.trim() || validateSchema(schema, content).length) return;
    setSaving(true);
    setError(undefined);
    try {
      if (editing) await client.updateMessage(editing.id, { name, content }, workspaceId);
      else await client.createMessage({ name, providerId: selected.providerId,
        providerVersion: selected.implementationVersion, content }, workspaceId);
      await load();
      setEditing(undefined); setContent(defaultsForSchema(schema));
      setName(`Message ${messages.length + 2}`);
    } catch (nextError) {
      setError(nextError instanceof Error ? nextError.message : "消息保存失败");
    } finally {
      setSaving(false);
    }
  }

  async function inspect(message: Message) {
    setEditing(message); setName(message.name); setProviderId(message.providerId); setContent(message.content);
    try {
      const history = await client.messageRevisions(message.id, 0, 100, workspaceId);
      setRevisions(history.items);
      if (history.items.length > 1) setDiff((await client.messageDiff(message.id,
        history.items[1]!.revision, history.items[0]!.revision, workspaceId)).changedPaths);
      else setDiff([]);
    } catch (nextError) { setError(nextError instanceof Error ? nextError.message : "修订历史加载失败"); }
  }

  async function messageAction(message: Message, kind: "copy" | "status") {
    if (!canWrite) return;
    try {
      if (kind === "copy") {
        const copyName = window.prompt("副本名称", `${message.name} copy`); if (!copyName) return;
        await client.copyMessage(message.id, copyName, workspaceId);
      } else await client.updateMessage(message.id,
        { status: message.status === "ACTIVE" ? "DISABLED" : "ACTIVE" }, workspaceId);
      await load();
    } catch (nextError) { setError(nextError instanceof Error ? nextError.message : "消息操作失败"); }
  }

  return (
    <div className="page resource-page">
      <section className="page-heading page-heading--compact">
        <div><p className="eyebrow">IMMUTABLE REVISION</p><h2>消息</h2><p>根据 Provider Message Schema 可视化编排内容，每次保存形成可追溯修订。</p></div>
        <Badge tone="info">Schema driven</Badge>
      </section>
      <div className="composer-layout">
        <section className="panel composer-panel">
          <PanelHeader title={editing ? `编辑 revision ${editing.revision}` : "新建消息"} description="保存内容变更会创建新的不可变 Revision" />
          <label className="simple-field"><span>名称</span><input readOnly={!canWrite} value={name} onChange={(event) => setName(event.target.value)} /></label>
          <label className="simple-field"><span>Provider</span><select disabled={!canWrite || Boolean(editing)} value={selected?.providerId ?? ""} onChange={(event) => setProviderId(event.target.value)}>
            {providers.map((provider) => <option value={provider.providerId} key={provider.providerId}>{provider.displayName} · {provider.implementationVersion}</option>)}
          </select></label>
          {error ? <div className="inline-error">{error}</div> : null}
          {editing && !selected ? <div className="inline-error">原 Provider 版本暂不可用；请安装相同版本，或取消编辑。</div> : null}
          {!schema && selected ? <div className="loading-row"><Spinner />正在读取 Message Schema…</div> : null}
          {schema ? <SchemaForm schema={schema} value={content} onChange={setContent} disabled={!canWrite} /> : null}
          {schema ? <TemplatePreview content={content} /> : null}
          <div className="form-actions"><Button variant="primary" disabled={!canWrite || !selected || !schema || saving || !name.trim() || validateSchema(schema, content).length > 0} onClick={() => void createMessage()}>{saving ? "保存中…" : editing ? "保存新 Revision" : "保存消息"}</Button>{editing ? <Button onClick={() => { setEditing(undefined); setName(`Message ${messages.length + 1}`); setContent(schema ? defaultsForSchema(schema) : {}); }}>取消编辑</Button> : null}</div>
          {editing ? <div className="api-safety-note"><span>Δ</span><p><strong>修订历史</strong><br />{revisions.map((item) => `r${item.revision}`).join(" → ") || "加载中"}<br />最近 Diff: {diff?.join(", ") || "无顶层字段变化"}</p></div> : null}
        </section>
        <section className="panel resource-list-panel">
          <div className="list-toolbar"><strong>消息修订</strong><Badge>{messages.length}</Badge><Button variant="ghost" onClick={() => void load()}>刷新</Button></div>
          {messages.length === 0 ? <EmptyState icon={<Icon name="message" />} title="还没有消息" description="左侧表单来自 Provider Schema，保存后可直接组合到任务。" /> : null}
          <div className="resource-card-list">{messages.map((message) => <article key={message.id}>
            <span className="resource-card-icon"><Icon name="message" /></span>
            <div><strong>{message.name}</strong><small>{message.providerId} · revision {message.revision}</small><code>{shortId(message.contentHash)}</code></div>
            <div className="heading-actions"><Badge tone="success">{message.status}</Badge><Button variant="ghost" onClick={() => void inspect(message)}>编辑/历史</Button><Button variant="ghost" disabled={!canWrite} onClick={() => void messageAction(message, "copy")}>复制</Button><Button variant="ghost" disabled={!canWrite} onClick={() => void messageAction(message, "status")}>{message.status === "ACTIVE" ? "停用" : "启用"}</Button></div>
          </article>)}</div>
          {nextCursor ? <div className="load-more-row"><Button variant="ghost" onClick={() => void load(true)}>加载更多</Button></div> : null}
        </section>
      </div>
    </div>
  );
}
