import { useCallback, useEffect, useState } from "react";
import { type Audience, type AudienceImport, WePushClient } from "@wepush-next/api-client";
import { Badge, Button, EmptyState } from "@wepush-next/ui";
import { AudienceImportSource, type PreparedAudienceSource } from "./import-tools";
import { PanelHeader, shortId, downloadBlob, Icon } from "./feature-shared";

export function AudiencesPage({ client, workspaceId, canWrite = true }: { client: WePushClient; workspaceId: string; canWrite?: boolean }) {
  const [audiences, setAudiences] = useState<Audience[]>([]);
  const [name, setName] = useState("Sample audience");
  const [file, setFile] = useState<File>();
  const [format, setFormat] = useState<"CSV" | "TXT">("CSV");
  const [delimiter, setDelimiter] = useState<string>();
  const [headers, setHeaders] = useState<string[]>([]);
  const [itemIdColumn, setItemIdColumn] = useState("itemId");
  const [mapping, setMapping] = useState<Record<string, string>>({});
  const [targetAudienceId, setTargetAudienceId] = useState("");
  const [preview, setPreview] = useState<AudienceImport>();
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string>();
  const [nextCursor, setNextCursor] = useState<string>();

  const load = useCallback(async () => {
    try {
      const page = await client.audiencePage({}, workspaceId);
      setAudiences(page.items); setNextCursor(page.page.nextCursor);
    } catch (nextError) {
      setError(nextError instanceof Error ? nextError.message : "受众加载失败");
    }
  }, [client, workspaceId]);
  useEffect(() => { void load(); }, [load]);

  async function loadMore() {
    if (!nextCursor) return;
    try {
      const page = await client.audiencePage({ cursor: nextCursor }, workspaceId);
      setAudiences((current) => [...current, ...page.items]);
      setNextCursor(page.page.nextCursor);
    } catch (nextError) {
      setError(nextError instanceof Error ? nextError.message : "受众加载失败");
    }
  }

  function chooseSource(source?: PreparedAudienceSource) {
    if (!canWrite) return;
    setFile(source?.file); setPreview(undefined); setHeaders(source?.headers ?? []);
    setFormat(source?.format ?? "CSV"); setDelimiter(source?.delimiter); setError(undefined);
    if (!source) { setMapping({}); setItemIdColumn("itemId"); return; }
    const guessed = source.format === "TXT" ? "value" : source.headers.find((item) => /^(item_?id|id|mobile|email|phone|手机号|邮箱|号码)$/i.test(item)) ?? source.headers[0] ?? "itemId";
    setItemIdColumn(guessed);
    setMapping(source.format === "TXT" ? { value: "recipient" } : Object.fromEntries(source.headers
      .filter((item) => item !== guessed || !/^(item_?id|id)$/i.test(item)).map((item) => [item, item])));
  }

  useEffect(() => { if (!canWrite) { setFile(undefined); setPreview(undefined); setMapping({}); setHeaders([]); } }, [canWrite]);

  // The server's preview represents a specific file and mapping; changing inputs
  // invalidates it before any snapshot can be committed.
  useEffect(() => { setPreview(undefined); }, [name, file, format, delimiter, itemIdColumn, mapping, targetAudienceId]);

  async function uploadAudience() {
    if (!canWrite || !file || saving || !name.trim()) return;
    const fieldMapping = Object.fromEntries(Object.entries(mapping).filter(([, value]) => value.trim()).map(([key, value]) => [key, value.trim()]));
    if (new Set(Object.values(fieldMapping)).size !== Object.values(fieldMapping).length) { setError("映射目标字段不能重复。"); return; }
    setSaving(true);
    setError(undefined);
    try {
      setPreview(await client.uploadAudience(file, { name, audienceId: targetAudienceId || undefined,
        format, itemIdColumn, delimiter, fieldMapping }, workspaceId));
    } catch (nextError) {
      setError(nextError instanceof Error ? nextError.message : "受众导入失败");
    } finally {
      setSaving(false);
    }
  }

  async function commitImport() {
    if (!canWrite || !preview || saving) return; setSaving(true);
    try { await client.commitAudienceImport(preview.id, workspaceId); setPreview(undefined); await load(); }
    catch (nextError) { setError(nextError instanceof Error ? nextError.message : "快照提交失败"); }
    finally { setSaving(false); }
  }

  async function downloadErrors() {
    if (!preview) return;
    const blob = await client.downloadAudienceImportErrors(preview.id, workspaceId);
    downloadBlob(blob, `audience-import-${preview.id}-errors.csv`);
  }

  return (
    <div className="page resource-page">
      <section className="page-heading page-heading--compact">
        <div><p className="eyebrow">STREAMING SNAPSHOT INPUT</p><h2>受众</h2><p>Excel、CSV、TXT 或粘贴名单，上传后由 Service 预览、去重和生成不可变快照。</p></div>
        <Badge tone="success">Excel · CSV · TXT</Badge>
      </section>
      <div className="composer-layout">
        <section className="panel composer-panel">
          <PanelHeader title="导入受众" description="选择文件 → 字段映射 → 预览 → 提交快照" />
          <label className="simple-field"><span>名称</span><input disabled={!canWrite || saving} value={name} onChange={(event) => setName(event.target.value)} /></label>
          <label className="simple-field"><span>更新已有受众（可选）</span><select disabled={!canWrite || saving} value={targetAudienceId} onChange={(event) => setTargetAudienceId(event.target.value)}><option value="">创建新受众</option>{audiences.map((item) => <option key={item.id} value={item.id}>{item.name} · r{item.revision}</option>)}</select></label>
          <AudienceImportSource onPrepared={chooseSource} disabled={!canWrite || saving} />
          {headers.length ? <><label className="simple-field"><span>itemId 字段</span><select disabled={!canWrite || saving} value={itemIdColumn} onChange={(event) => setItemIdColumn(event.target.value)}>{headers.map((header) => <option key={header}>{header}</option>)}</select></label>
            <div className="field-mapping"><strong>字段映射（可将 ID 同时映射为消息变量）</strong><small>配置至少一个映射时，空白列会被忽略；全部留空则使用 Service 默认映射。</small>{headers.map((header) => <label className="simple-field" key={header}><span>{header} →</span><input disabled={!canWrite || saving} value={mapping[header] ?? ""} onChange={(event) => setMapping((current) => ({ ...current, [header]: event.target.value }))} /></label>)}</div></> : null}
          {error ? <div className="inline-error">{error}</div> : null}
          <div className="form-actions"><Button variant="primary" disabled={!canWrite || saving || !name.trim() || !file} onClick={() => void uploadAudience()}>{saving ? "流式导入中…" : "上传并预览"}</Button></div>
          {preview ? <div className="import-preview"><div className="run-counter-grid"><div><span>总行数</span><strong>{preview.totalRows}</strong></div><div><span>接受</span><strong>{preview.acceptedRows}</strong></div><div><span>错误</span><strong>{preview.rejectedRows}</strong></div><div><span>重复</span><strong>{preview.duplicateRows}</strong></div></div>
            <div className="result-table"><div className="result-row result-row--header"><span>Item</span><span>字段</span><span>状态</span><span>行</span><span>说明</span></div>{[...preview.acceptedPreview, ...preview.errorPreview].slice(0, 20).map((row) => <div className="result-row" key={row.sequence}><span>{row.itemId}</span><span>{Object.keys(row.fields).join(", ")}</span><span><Badge tone={row.accepted ? "success" : "danger"}>{row.accepted ? "ACCEPT" : "ERROR"}</Badge></span><span>{row.sequence}</span><span>{row.errorMessage || "—"}</span></div>)}</div>
            <p className="api-description">将仅保存 {preview.acceptedRows} 条接受记录；错误和重复记录不会进入快照。</p><div className="form-actions"><Button variant="primary" disabled={!canWrite || !preview.acceptedRows || saving} onClick={() => void commitImport()}>确认并生成 Snapshot</Button>{preview.rejectedRows ? <Button onClick={() => void downloadErrors()}>下载错误行 CSV</Button> : null}</div></div> : null}
        </section>
        <section className="panel resource-list-panel">
          <div className="list-toolbar"><strong>受众快照</strong><Badge>{audiences.length}</Badge><Button variant="ghost" onClick={() => void load()}>刷新</Button></div>
          {audiences.length === 0 ? <EmptyState icon={<Icon name="people" />} title="还没有受众" description="上传 Excel/CSV 或粘贴名单，核对预览后形成第一份不可变快照。" /> : null}
          <div className="resource-card-list">{audiences.map((audience) => <article key={audience.id}>
            <span className="resource-card-icon"><Icon name="people" /></span>
            <div><strong>{audience.name}</strong><small>{audience.recordCount} recipients · revision {audience.revision}</small><code>{shortId(audience.contentHash)}</code></div>
            <Badge tone="success">{audience.status}</Badge>
          </article>)}</div>
          {nextCursor ? <div className="load-more-row"><Button variant="ghost" onClick={() => void loadMore()}>加载更多</Button></div> : null}
        </section>
      </div>
    </div>
  );
}
