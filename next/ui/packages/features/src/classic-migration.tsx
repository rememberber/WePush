import { useEffect, useRef, useState } from "react";
import { ApiError, type ClassicMigrationEntry, type ClassicMigrationPreview, type ClassicMigrationResult, type WePushClient } from "@wepush-next/api-client";
import { Badge, Button } from "@wepush-next/ui";
import "./classic-migration.css";

const maxBytes = 32 * 1024 * 1024;
const pageSize = 50;
const typeLabels = { ACCOUNT: "账号", MESSAGE: "消息模板", AUDIENCE: "受众名单", JOB: "任务（停用）", SCHEDULE: "调度（停用）" } as const;
const statusLabels = { READY: "可导入", DUPLICATE: "跳过重复", SKIP: "需手动处理" } as const;

function secureDestination(baseUrl: string): boolean {
  try {
    const url = new URL(baseUrl || window.location.origin, window.location.href);
    return url.protocol === "https:" || (url.protocol === "http:" && ["localhost", "127.0.0.1", "[::1]"].includes(url.hostname));
  } catch { return false; }
}
function errorText(problem: unknown): string {
  if (problem instanceof ApiError) {
    if (problem.status === 401 || problem.status === 403) return "当前身份无迁移权限，请在设置中使用目标工作区管理员 API Token。";
    try {
      const body = JSON.parse(problem.responseBody) as { detail?: string; code?: string };
      if (body.code === "CLASSIC_PREVIEW_CHANGED") return "源文件或目标资源状态已变化，请重新预览。";
      if (body.code === "CLASSIC_IMPORT_ROLLED_BACK") return "导入失败，已回滚本次所有新资源和凭据；请重新预览后检查配置。";
      if (body.code?.startsWith("CLASSIC_") && body.detail) return body.detail;
    } catch { /* don't surface arbitrary server HTML or sensitive content */ }
    return `迁移请求失败（HTTP ${problem.status}）。`;
  }
  return "迁移请求未完成，请检查 Service 连接。";
}

export function ClassicMigrationPage({ client, workspaceId }: { client: WePushClient; workspaceId: string }) {
  const [file, setFile] = useState<File>();
  const [scheduleTimezone,setScheduleTimezone]=useState("");
  const [consent, setConsent] = useState(false);
  const [preview, setPreview] = useState<ClassicMigrationPreview>();
  const [result, setResult] = useState<ClassicMigrationResult>();
  const [backupOpened, setBackupOpened] = useState(false);
  const [backupConfirmed, setBackupConfirmed] = useState(false);
  const [busy, setBusy] = useState<"preview" | "commit">();
  const [error, setError] = useState<string>();
  const [filter, setFilter] = useState<"ALL" | ClassicMigrationEntry["status"]>("ALL");
  const [page, setPage] = useState(0);
  const input = useRef<HTMLInputElement>(null);
  const pending = useRef<AbortController | undefined>(undefined);
  useEffect(() => {
    pending.current?.abort(); pending.current = undefined;
    setFile(undefined); setConsent(false); setPreview(undefined); setResult(undefined); setBackupOpened(false);
    setBackupConfirmed(false); setFilter("ALL"); setPage(0); setError(undefined); setBusy(undefined);
    if (input.current) input.current.value = "";
    return () => pending.current?.abort();
  }, [workspaceId, client]);
  const selectFile = (selected?: File) => {
    setPreview(undefined);setResult(undefined);setBackupOpened(false);setBackupConfirmed(false);setConsent(false);setError(undefined);setPage(0);
    if (selected && (selected.size < 16 || selected.size > maxBytes)) {
      setFile(undefined);setError("请选择 32 MiB 以内的有效 Classic SQLite 数据库文件。");return;
    }
    setFile(selected);
  };
  const canUpload = secureDestination(client.baseUrl);
  const inspect = async () => {
    if (!file || !consent || !canUpload || pending.current) return;
    const controller=new AbortController(); pending.current=controller;
    setBusy("preview");setError(undefined);setPreview(undefined);setResult(undefined);setBackupOpened(false);setBackupConfirmed(false);
    try {
      const data=await client.previewClassicMigration(file,workspaceId,controller.signal,scheduleTimezone);
      if(!controller.signal.aborted){setPreview(data);setFilter("ALL");setPage(0);}
    } catch(problem){if(!controller.signal.aborted)setError(errorText(problem));}
    finally{if(pending.current===controller){pending.current=undefined;setBusy(undefined);}}
  };
  const backup = () => {
    if(!file || !preview || busy) return;
    const url=URL.createObjectURL(file), link=document.createElement("a");
    const date=new Date().toISOString().slice(0,10);
    link.href=url;link.download=`WePush-Classic-backup-${date}-${preview.sha256.slice(0,12)}.db`;
    document.body.appendChild(link);link.click();link.remove();window.setTimeout(()=>URL.revokeObjectURL(url),30_000);
    setBackupOpened(true);setBackupConfirmed(false);
  };
  const commit = async () => {
    if(!file||!preview||!backupConfirmed||!consent||!canUpload||!preview.readyCount||pending.current)return;
    const controller=new AbortController();pending.current=controller;
    setBusy("commit");setError(undefined);
    try {
      const data=await client.commitClassicMigration(file,preview.fingerprint,workspaceId,controller.signal,scheduleTimezone);
      if(!controller.signal.aborted) {setResult(data);setFile(undefined);setPreview(undefined);setBackupConfirmed(false);setBackupOpened(false);setConsent(false);if(input.current)input.current.value="";}
    } catch(problem){if(!controller.signal.aborted){setError(problem instanceof ApiError ? errorText(problem) : "导入结果暂无法确认，请重新预览，先检查已导入项再重试。");setPreview(undefined);setBackupOpened(false);setBackupConfirmed(false);}}
    finally{if(pending.current===controller){pending.current=undefined;setBusy(undefined);}}
  };
  const visible=preview?.entries.filter(row=>filter==="ALL"||row.status===filter)??[];
  const pageCount=Math.max(1,Math.ceil(visible.length/pageSize));
  return <section className="classic-migration" aria-label="Classic 迁移助手">
    <div className="panel classic-migration-intro">
      <h2>Classic → Next 迁移助手</h2>
      <p>从 WePush Classic 5 的 SQLite 数据库导入账号、消息模板、受众名单及明确兼容的停用任务和调度。预览不会写入 Next；导入也不会修改 Classic、执行任务、触发发送或验证真实账号。</p>
      <ol className="classic-migration-steps">
        <li><strong>准备文件</strong>完全退出 Classic 后，复制用户目录 <code>~/.WePush5/WePush.db</code>（Windows：<code>%USERPROFILE%\.WePush5\WePush.db</code>）。如还有 <code>-wal</code> 文件，请重新正常关闭 Classic 后再复制以免遗漏数据。</li>
        <li><strong>预览</strong>查看可导入项、同名冲突和未支持格式。</li>
        <li><strong>备份并导入</strong>保存原始数据库备份，确认当前 Workspace 后一次性导入兼容数据。</li>
      </ol>
      <p className="inline-warning">原始数据库可能包含明文账号密钥和个人联系信息。仅上传至自己信任的本地或 HTTPS Service；备份保管好，不要分享。Next 的凭据进入加密 Secret Store，新增账号默认停用待核对。</p>
      <div className="classic-migration-file">
        <label htmlFor="classic-db-file">Classic 数据库副本（最多 32 MiB）</label>
        <input id="classic-db-file" ref={input} type="file" accept=".db,.sqlite,.sqlite3,application/x-sqlite3" disabled={Boolean(busy)} onChange={event=>selectFile(event.target.files?.[0])}/>
        {file?<p>{file.name} · {(file.size/1024/1024).toFixed(2)} MiB</p>:null}
      </div>
      <label>Classic 原本地调度时区（可选，留空则跳过调度）<input value={scheduleTimezone} maxLength={64} placeholder="Asia/Shanghai" disabled={Boolean(busy)} onChange={event=>{setScheduleTimezone(event.target.value.trim());setPreview(undefined);setBackupOpened(false);setBackupConfirmed(false);}} /></label>
      <p className="classic-target">目标：<code>{client.baseUrl || window.location.origin}</code> · Workspace <code>{workspaceId}</code></p>
      {!canUpload?<p role="alert" className="inline-error">当前 Service 是非 localhost 的 HTTP 连接。请使用 HTTPS 或本地连接，避免明文传输数据库。</p>:null}
      <label className="classic-check"><input type="checkbox" checked={consent} disabled={!file||Boolean(busy)} onChange={event=>setConsent(event.target.checked)}/> 我已备份源文件并确认目标 Service 可信，同意仅向该 Service 提交 Classic 数据库进行解析。</label>
      <div className="form-actions"><Button variant="primary" disabled={!file||!consent||!canUpload||Boolean(busy)} onClick={()=>void inspect()}>{busy==="preview"?"正在读取预览…":"读取并预览"}</Button></div>
      {error?<div className="inline-error" role="alert">{error}</div>:null}
    </div>
    {preview?<div className="panel classic-migration-preview">
      <h3>迁移预览</h3>
      <div className="classic-counts"><Badge tone="success">可导入 {preview.readyCount}</Badge><Badge tone="warning">需手动处理 {preview.skippedCount}</Badge><Badge tone="neutral">重复 {preview.duplicateCount}</Badge></div>
      <p>新资源名称添加 Classic 前缀和原 ID；任何现有同名资源都不会被覆盖。模板仅转换简单位置变量；复杂任务和调度、历史、外部 SQL/自动重导入设置和本地附件不自动导入。复杂格式保留在原备份中。</p>
      <p className="classic-hash">源文件 SHA-256：<code>{preview.sha256}</code></p>
      <label className="classic-filter">筛选 <select value={filter} disabled={Boolean(busy)} onChange={event=>{setFilter(event.target.value as typeof filter);setPage(0);}}><option value="ALL">全部</option><option value="READY">可导入</option><option value="SKIP">需手动处理</option><option value="DUPLICATE">重复</option></select></label>
      <div className="classic-migration-table" tabIndex={0} aria-label="迁移项目列表"><table><thead><tr><th>类型 / ID</th><th>目标资源名称</th><th>渠道</th><th>结果</th><th>说明</th></tr></thead><tbody>
        {visible.slice(page*pageSize,(page+1)*pageSize).map(entry=><tr key={`${entry.kind}:${entry.classicId}`}><td>{typeLabels[entry.kind]} #{entry.classicId}</td><td>{entry.name}{entry.kind==="AUDIENCE" && entry.status==="READY"?<small>{entry.recipientCount} 条</small>:null}</td><td>{entry.providerId||"—"}</td><td><Badge tone={entry.status==="READY"?"success":entry.status==="DUPLICATE"?"neutral":"warning"}>{statusLabels[entry.status]}</Badge></td><td>{entry.reason}</td></tr>)}
        {!visible.length?<tr><td colSpan={5}>无符合条件的项目。</td></tr>:null}
      </tbody></table></div>
      {pageCount>1?<div className="form-actions"><Button disabled={page===0} onClick={()=>setPage(p=>p-1)}>上一页</Button><span>{page+1} / {pageCount}</span><Button disabled={page+1>=pageCount} onClick={()=>setPage(p=>p+1)}>下一页</Button></div>:null}
      <h3>备份与确认</h3>
      <Button disabled={Boolean(busy)} onClick={backup}>下载原始数据库备份</Button>
      <label className="classic-check"><input type="checkbox" checked={backupConfirmed} disabled={!backupOpened||!preview.readyCount||Boolean(busy)} onChange={event=>setBackupConfirmed(event.target.checked)}/> 我已确认备份文件保存成功，接受上述跳过项，并导入 {preview.readyCount} 个兼容资源至当前 Workspace。</label>
      <div className="form-actions"><Button variant="primary" disabled={!backupConfirmed||!preview.readyCount||Boolean(busy)} onClick={()=>void commit()}>{busy==="commit"?"正在事务导入…":`确认导入 ${preview.readyCount} 项`}</Button></div>
    </div>:null}
    {result?<div className="panel inline-success" role="status"><h3>迁移完成</h3><p>已导入 {result.imported} 项：账号 {result.accounts}、消息模板 {result.messages}、受众名单 {result.audiences}、任务 {result.jobs ?? 0}、调度 {result.schedules ?? 0}。任务和调度默认停用，调度须核对时区后再启用。请在相应配置页核对数据，手动启用需要的账号，先使用 Dry Run 验证后再决定是否正式发送。</p><p>Classic 源数据未修改，本次没有发送消息。</p></div>:null}
  </section>;
}
