import { useCallback, useEffect, useRef, useState } from "react";
import { ApiError, type Artifact, type RunItemResult, type RetryConfirmation, WePushClient } from "@wepush-next/api-client";
import { Badge, Button, EmptyState, Spinner } from "@wepush-next/ui";
import { type PageId } from "./navigation";
import { RunItemDelivery } from "./run-item-delivery";
import { prettyBody, shortId, formatTime, formatBytes, downloadBlob, runTone, Icon } from "./feature-shared";
import { useRunPages } from "./use-run-pages";
import { terminalRun, useRunEvents } from "./use-run-events";
export type { VisibleRunEvent } from "./use-run-events";

type RetryAttempt = { preview: RetryConfirmation; key: string; uncertain: boolean };
type CommandType = "pause" | "resume" | "cancel" | "concurrency";
type PendingWrite = { type: string; runId: string };
const retryStates: RetryConfirmation["states"] = ["FAILED", "UNSENT"];
const itemDelivery = (row: RunItemResult, dryRun: boolean) => row.deliveryStatus ??
  (dryRun || ["UNSENT", "SKIPPED"].includes(row.state) ? "NOT_APPLICABLE" : row.state === "SUCCEEDED" ? "NOT_VERIFIED" : "UNKNOWN");

function requestKey(): string {
  return typeof crypto.randomUUID === "function" ? crypto.randomUUID() :
    Array.from(crypto.getRandomValues(new Uint8Array(16)), byte => byte.toString(16).padStart(2, "0")).join("");
}
function errorText(problem: unknown, fallback: string) {
  return problem instanceof Error ? problem.message : fallback;
}

export function RunsPage({ client, workspaceId, onNavigate, canCheckReceipt, canWrite = true, requestedRunId }: {
  canCheckReceipt?: boolean; canWrite?: boolean; requestedRunId?: string; client: WePushClient; workspaceId: string; onNavigate: (page: PageId) => void;
}) {
  const [selectedId, setSelectedId] = useState<string | undefined>(requestedRunId);
  const [runSearch, setRunSearch] = useState("");
  const [runStatus, setRunStatus] = useState("");
  const [itemSearch, setItemSearch] = useState("");
  const [itemState, setItemState] = useState("");
  const [deliveryState, setDeliveryState] = useState("");
  const [commandError, setCommandError] = useState<string>();
  const [concurrency, setConcurrency] = useState(8);
  const [commandBusy, setCommandBusy] = useState<string>();
  const [downloadBusy, setDownloadBusy] = useState<string>();
  const writeLock = useRef<PendingWrite | undefined>(undefined);
  const downloadLock = useRef(false);
  const mounted = useRef(false);
  const requests = useRef<{ client: WePushClient; workspaceId: string; commands: Map<string, string>; retries: Map<string, RetryAttempt>; exports: Set<string> }>({
    client, workspaceId, commands: new Map(), retries: new Map(), exports: new Set(),
  });
  if (requests.current.client !== client || requests.current.workspaceId !== workspaceId) {
    requests.current = { client, workspaceId, commands: new Map(), retries: new Map(), exports: new Set() };
  }
  const [, updateAttempts] = useState(0);
  const notifyAttempts = () => updateAttempts(value => value + 1);

  useEffect(() => { mounted.current = true; return () => { mounted.current = false; }; }, []);
  useEffect(() => { if (requestedRunId) setSelectedId(requestedRunId); }, [requestedRunId]);
  const runLoader = useCallback((cursor: string | undefined, signal: AbortSignal) => client.runPage({
    cursor, name: runSearch || undefined, status: runStatus || undefined,
  }, workspaceId, signal), [client, workspaceId, runSearch, runStatus]);
  const runPages = useRunPages(runLoader, row => row.id);
  const listed = runPages.rows.find(row => row.id === selectedId);
  const pinnedId = selectedId && !listed ? selectedId : undefined;
  const pinnedLoader = useCallback(async (_cursor: string | undefined, signal: AbortSignal) => ({
    items: pinnedId ? [await client.run(pinnedId, workspaceId, signal)] : [], page: { hasMore: false },
  }), [client, workspaceId, pinnedId]);
  const pinned = useRunPages(pinnedLoader, row => row.id, pinnedId ? 1500 : 0);
  const pinnedRun = pinned.rows.find(row => row.id === pinnedId);
  const selected = listed ?? pinnedRun ?? (selectedId === undefined ? runPages.rows[0] : undefined);
  const selectionId = selected?.id;
  const runs = pinnedRun && !runPages.rows.some(row => row.id === pinnedRun.id) ? [pinnedRun, ...runPages.rows] : runPages.rows;
  const currentSelection = useRef({ client, workspaceId, id: selectionId, canWrite });
  currentSelection.current = { client, workspaceId, id: selectionId, canWrite };
  const current = (runId: string) => mounted.current && currentSelection.current.client === client
    && currentSelection.current.workspaceId === workspaceId && currentSelection.current.id === runId;

  useEffect(() => {
    setCommandError(undefined); setItemSearch(""); setItemState(""); setDeliveryState("");
    setConcurrency(8);
    if (selectionId && selectedId === undefined) setSelectedId(selectionId);
  }, [selectionId, client, workspaceId]); // effective selection, not the stale requested id
  useEffect(() => {
    if (selectionId && selected) {
      // A state transition allows a future reverse/repeated command to use
      // a new idempotency identity; identical retries in the same state reuse it.
      for (const key of requests.current.commands.keys()) {
        if (key.startsWith(selectionId + ":") && !key.startsWith(selectionId + ":" + selected.state + ":")) {
          requests.current.commands.delete(key);
        }
      }
    }
  }, [selectionId, selected?.state]);
  const resultLoader = useCallback(async (cursor: string | undefined, signal: AbortSignal) => selectionId
    ? client.runItems(selectionId, cursor, 100, workspaceId, signal) : { items: [], page: { hasMore: false } },
  [client, workspaceId, selectionId]);
  const resultPages = useRunPages(resultLoader, row => row.itemId, selectionId ? 1500 : 0);
  const artifactLoader = useCallback(async (_cursor: string | undefined, signal: AbortSignal) => ({
    items: selectionId ? await client.runArtifacts(selectionId, workspaceId, signal) : [], page: { hasMore: false },
  }), [client, workspaceId, selectionId]);
  const artifactPages = useRunPages(artifactLoader, row => row.id, 0);
  const refreshRuns = runPages.refresh;
  const refreshArtifacts = artifactPages.refresh;
  const refreshItems = resultPages.refresh;
  const refreshPinned = pinned.refresh;
  const refreshAll = useCallback(() => {
    void refreshRuns();
    void refreshPinned();
    void refreshItems();
    void refreshArtifacts();
  }, [refreshRuns, refreshPinned, refreshItems, refreshArtifacts]);
  const events = useRunEvents(client, workspaceId, selectionId, selected?.state, refreshAll);

  const filteredResults = resultPages.rows.filter(row => (!itemState || row.state === itemState)
    && (!deliveryState || itemDelivery(row, Boolean(selected?.dryRun)) === deliveryState)
    && (!itemSearch.trim() || [row.itemId, row.externalRequestId, row.providerCode, row.receiptReference]
      .some(value => value?.toLowerCase().includes(itemSearch.trim().toLowerCase()))));
  const retryAttempt = selectionId ? requests.current.retries.get(selectionId) : undefined;
  const retryConfirmation = retryAttempt?.preview;
  const error = runPages.error;
  const resultError = resultPages.error || artifactPages.error;
  const loading = runPages.loading;
  const runsCursor = runPages.cursor;
  const resultsCursor = resultPages.cursor;
  const resultsLoading = resultPages.loading || resultPages.appending;
  const artifacts = artifactPages.rows;
  const artifactsLoading = artifactPages.loading;
  const exportBusy = commandBusy === "export";

  function beginWrite(type: string, runId: string): PendingWrite | undefined {
    if (!canWrite || !currentSelection.current.canWrite || !current(runId) || writeLock.current) return;
    const lock = { type, runId };
    writeLock.current = lock;
    setCommandBusy(type); setCommandError(undefined);
    return lock;
  }
  function endWrite(lock: PendingWrite) {
    if (writeLock.current === lock) {
      writeLock.current = undefined;
      if (mounted.current) setCommandBusy(undefined);
    }
  }
  function failed(runId: string, problem: unknown, fallback: string) {
    if (current(runId)) setCommandError(errorText(problem, fallback));
  }

  async function issueCommand(type: CommandType) {
    if (!selected || !canWrite) return;
    const run = selected;
    if (type === "pause" && run.state !== "RUNNING" || type === "resume" && run.state !== "PAUSED" ||
      type === "cancel" && !["PENDING", "RUNNING", "PAUSED", "RECOVERING"].includes(run.state) ||
      type === "concurrency" && (!["RUNNING", "PAUSED"].includes(run.state) || !Number.isInteger(concurrency) || concurrency < 1 || concurrency > 256)) return;
    const lock = beginWrite(type, run.id);
    if (!lock) return;
    const registry = requests.current;
    const identity = run.id + ":" + run.state + ":" + type + (type === "concurrency" ? ":" + concurrency : "");
    const key = registry.commands.get(identity) ?? requestKey();
    registry.commands.set(identity, key);
    try {
      if (type === "pause") await client.pauseRun(run.id, key, workspaceId);
      if (type === "resume") await client.resumeRun(run.id, key, workspaceId);
      if (type === "cancel") await client.cancelRun(run.id, "web-ui", key, workspaceId);
      if (type === "concurrency") await client.changeRunConcurrency(run.id, concurrency, key, workspaceId);
      if (current(run.id)) refreshAll();
    } catch (problem) {
      if (problem instanceof ApiError && problem.status === 409) registry.commands.delete(identity);
      failed(run.id, problem, "运行命令失败");
    } finally { endWrite(lock); }
  }

  async function createResultExport() {
    if (!selected || !terminalRun(selected.state)) return;
    const runId = selected.id;
    const registry = requests.current;
    // Artifact creation is not idempotent on older Service releases. A lost
    // response must trigger checking Artifacts, not an automatic second POST.
    if (registry.exports.has(runId)) return;
    const lock = beginWrite("export", runId);
    if (!lock) return;
    registry.exports.add(runId);
    try {
      const artifact = await client.createResultExport(runId, workspaceId);
      registry.exports.delete(runId);
      if (current(runId)) { artifactPages.patch(rows => [artifact, ...rows.filter(row => row.id !== artifact.id)]); void refreshArtifacts(); }
    } catch (problem) {
      if (problem instanceof ApiError && problem.status >= 400 && problem.status < 500) registry.exports.delete(runId);
      if (current(runId)) { failed(runId, problem, "结果导出失败"); void refreshArtifacts(); }
    } finally { endWrite(lock); }
  }

  async function downloadArtifact(artifact: Artifact) {
    if (!selected || downloadLock.current) return;
    const runId = selected.id;
    downloadLock.current = true; setDownloadBusy(artifact.id); setCommandError(undefined);
    try {
      const blob = await client.downloadArtifact(artifact.id, workspaceId);
      if (current(runId)) downloadBlob(blob, artifact.originalName);
    } catch (problem) { failed(runId, problem, "Artifact 下载失败"); }
    finally { downloadLock.current = false; if (mounted.current) setDownloadBusy(undefined); }
  }

  async function checkReceipt(result: RunItemResult) {
    if (!canCheckReceipt || !canWrite || !selected || selected.dryRun || !terminalRun(selected.state) || result.runId !== selected.id
      || result.providerCode !== "ALIYUN_OK" || !result.receiptReference || ["DELIVERED", "DELIVERY_FAILED"].includes(result.deliveryStatus ?? "")) return;
    const lock = beginWrite("receipt", result.runId);
    if (!lock) return;
    try {
      const receipt = await client.checkDeliveryReceipt(result.runId, result.itemId, workspaceId);
      if (current(result.runId)) resultPages.patch(rows => rows.map(item => item.runId === result.runId && item.itemId === result.itemId
        ? { ...item, deliveryStatus: receipt.deliveryStatus, deliveryCheckedAt: receipt.checkedAt } : item));
    } catch (problem) { failed(result.runId, problem, "回执查询失败"); }
    finally { endWrite(lock); }
  }

  async function prepareRetry() {
    if (!canCheckReceipt || !canWrite || !selected || selected.dryRun || !terminalRun(selected.state) || selected.counters.failed + selected.counters.unsent <= 0) return;
    const runId = selected.id;
    const registry = requests.current;
    if (registry.retries.has(runId)) return;
    const lock = beginWrite("retry-preview", runId);
    if (!lock) return;
    try {
      const preview = await client.confirmRetry(runId, retryStates, workspaceId);
      if (preview.sourceRunId !== runId || !preview.states.length || preview.states.some(state => !retryStates.includes(state)) || preview.itemCount <= 0)
        throw new Error("重发预览范围与选择不一致，请重新核对。");
      if (current(runId)) { registry.retries.set(runId, { preview, key: requestKey(), uncertain: false }); notifyAttempts(); }
    } catch (problem) { failed(runId, problem, "重发预览失败"); }
    finally { endWrite(lock); }
  }

  async function retryFailedItems() {
    if (!canCheckReceipt || !canWrite || !selected || selected.dryRun || !terminalRun(selected.state) || !retryAttempt || retryAttempt.preview.sourceRunId !== selected.id
      || retryAttempt.preview.states.some(state => !retryStates.includes(state))) return;
    const runId = selected.id;
    const registry = requests.current;
    const lock = beginWrite("retry", runId);
    if (!lock) return;
    try {
      const created = await client.retryRun(runId, retryAttempt.preview.states, retryAttempt.preview.confirmationToken, retryAttempt.key, workspaceId);
      registry.retries.delete(runId);
      if (current(runId)) {
        notifyAttempts();
        runPages.patch(rows => [created, ...rows.filter(row => row.id !== created.id)]);
        setSelectedId(created.id); refreshAll();
      }
    } catch (problem) {
      // A response may have been lost after the Service committed a new Run.
      // Retain exactly this preview and key, even after navigating away.
      retryAttempt.uncertain = true;
      if (current(runId)) {
        notifyAttempts();
        setCommandError(errorText(problem, "重发创建失败") + "。操作结果可能未知，请先在运行中心核对；再次确认将复用本次请求编号，不要重新创建预览盲目重发。");
      }
    } finally { endWrite(lock); }
  }

  return (
    <div className="page runs-page">
      <section className="page-heading page-heading--compact">
        <div><p className="eyebrow">EXECUTION OBSERVABILITY</p><h2>运行中心</h2><p>查看运行快照、实时状态、渠道受理结果与可重放事件。</p></div>
        <Button variant="primary" disabled={!canWrite} onClick={() => onNavigate("jobs")}>＋ 发起运行</Button>
      </section>
      {error ? <div className="connection-banner"><div className="banner-icon">!</div><div><strong>运行数据暂不可用</strong><p>{error}</p></div><Button onClick={() => void refreshRuns()}>重试</Button></div> : null}
      <div className="runs-layout">
        <section className="panel runs-list-panel">
          <div className="list-toolbar"><strong>最近运行</strong><Badge>{runs.length}</Badge><input placeholder="任务名" value={runSearch} onChange={(event) => setRunSearch(event.target.value)} /><select value={runStatus} onChange={(event) => setRunStatus(event.target.value)}><option value="">全部状态</option>{["PENDING", "RUNNING", "PAUSED", "RECOVERING", "CANCELLING", "SUCCEEDED", "PARTIAL", "FAILED", "CANCELLED"].map((state) => <option key={state}>{state}</option>)}</select><Button variant="ghost" onClick={() => void refreshRuns()}>筛选</Button></div>
          {loading ? <div className="loading-row"><Spinner />正在加载运行…</div> : null}
          {!loading && runs.length === 0 ? <EmptyState icon={<Icon name="pulse" />} title="还没有运行" description="创建 Job 后先发起一次 Dry Run 验证完整链路。" action={<Button disabled={!canWrite} onClick={() => onNavigate("jobs")}>创建任务</Button>} /> : null}
          {runs.map((run) => <button type="button" key={run.id} className={selected?.id === run.id ? "run-list-item run-list-item--active" : "run-list-item"} onClick={() => setSelectedId(run.id)}>
            <span className={`run-state-dot run-state-dot--${run.state.toLowerCase()}`} />
            <span><strong>{run.dryRun ? "Dry Run" : "Run"} · {shortId(run.id)}</strong><small>{formatTime(run.createdAt)} · {run.counters.total} items{pinnedRun?.id === run.id ? " · 已定位" : ""}</small></span>
            <Badge tone={runTone(run.state)}>{run.state}</Badge>
          </button>)}
          {runsCursor ? <div className="load-more-row"><Button variant="ghost" disabled={runPages.appending} onClick={() => void runPages.loadMore()}>加载更多 Runs</Button></div> : null}
        </section>
        <section className="panel run-detail-panel">
          {selected ? <>
            <div className="run-detail-heading"><div><p className="eyebrow">{selected.dryRun ? "DRY RUN" : selected.sourceRunId ? "RETRY RUN" : "LIVE RUN"}</p><h3>{selected.id}</h3><p>{selected.jobName} · {selected.sourceRunId ? `source ${selected.sourceRunId}` : selected.jobId}</p></div><Badge tone={runTone(selected.state)}>{selected.state}</Badge></div>
            <div className="run-command-bar">
              {selected.state === "RUNNING" ? <Button disabled={!canWrite || Boolean(commandBusy)} onClick={() => void issueCommand("pause")}>暂停</Button> : null}
              {selected.state === "PAUSED" ? <Button disabled={!canWrite || Boolean(commandBusy)} onClick={() => void issueCommand("resume")}>恢复</Button> : null}
              {["RUNNING", "PAUSED"].includes(selected.state) ? <><label><span>并发</span><input type="number" min={1} max={256} disabled={!canWrite || Boolean(commandBusy)} value={concurrency} onChange={(event) => setConcurrency(Number(event.target.value))} /></label><Button disabled={!canWrite || Boolean(commandBusy)} onClick={() => void issueCommand("concurrency")}>应用</Button></> : null}
              {["PENDING", "RUNNING", "PAUSED", "RECOVERING"].includes(selected.state) ? <Button variant="ghost" disabled={!canWrite || Boolean(commandBusy)} onClick={() => void issueCommand("cancel")}>取消运行</Button> : null}
              {canCheckReceipt && !selected.dryRun && ["CANCELLED", "SUCCEEDED", "PARTIAL", "FAILED"].includes(selected.state) && (selected.counters.failed + selected.counters.unsent > 0) ? <Button variant="primary" disabled={!canWrite || Boolean(commandBusy || retryConfirmation)} onClick={() => void prepareRetry()}>重发失败或未发送项</Button> : null}
              {terminalRun(selected.state) && selected.counters.unknown > 0 ? <Button variant="ghost" onClick={() => { setItemState("UNKNOWN"); setDeliveryState(""); setItemSearch(""); }}>查看未知项并核对</Button> : null}
              {commandBusy ? <span><Spinner />正在提交 {commandBusy}…</span> : null}
            </div>
            {commandError || resultError ? <div className="inline-error">{commandError || resultError}</div> : null}
            {selected.dryRun && terminalRun(selected.state) && selected.counters.failed + selected.counters.unsent > 0 ? <p className="api-description">Dry Run 不使用正式重发入口；请从任务重新发起 Dry Run，兼容旧版本 Service 时也不会误触发正式发送。</p> : null}
            {terminalRun(selected.state) && selected.counters.unknown > 0 ? <p className="api-description">未知项可能已被渠道受理；仅进行回执核验或人工对账，不在此重发，以避免重复投递。</p> : null}
            {retryConfirmation && retryConfirmation.sourceRunId === selected.id ? <div className="live-confirmation"><h3>重发确认</h3><p>来源 Run: {retryConfirmation.sourceRunId}</p><p>状态: {retryConfirmation.states.join(", ")}</p><p>将创建关联的新 Run，共 {retryConfirmation.itemCount} 个 Item。</p>{retryAttempt?.uncertain ? <p className="inline-error">响应可能丢失；再次确认复用同一请求编号。</p> : null}<div className="form-actions"><Button variant="primary" disabled={!canWrite || Boolean(commandBusy)} onClick={() => void retryFailedItems()}>确认重发</Button><Button disabled={Boolean(commandBusy || retryAttempt?.uncertain)} onClick={() => { requests.current.retries.delete(selected.id); notifyAttempts(); }}>取消</Button></div></div> : null}
            <div className="run-counter-grid">
              {Object.entries(selected.counters).map(([name, value]) => <div key={name}><span>{name}</span><strong>{value}</strong></div>)}
            </div>
            <div className="event-heading result-heading"><div><h3>Item Results</h3><p>持久化明细 · 渠道受理不代表最终送达</p></div><div className="heading-actions"><Badge tone="neutral">{resultPages.rows.length} loaded</Badge>{["CANCELLED", "SUCCEEDED", "PARTIAL", "FAILED"].includes(selected.state) ? <Button variant="ghost" disabled={!canWrite || Boolean(commandBusy) || requests.current.exports.has(selected.id)} onClick={() => void createResultExport()}>{exportBusy ? "生成中…" : "导出 CSV"}</Button> : null}</div></div>
            {requests.current.exports.has(selected.id) && !exportBusy ? <p className="api-description">导出响应可能丢失，请先检查 Artifacts，避免重复生成。<Button variant="ghost" onClick={() => void refreshArtifacts()}>刷新 Artifacts</Button></p> : null}
            <div className="list-toolbar"><input aria-label="搜索已加载明细" placeholder="Item / Provider / 回执编号" value={itemSearch} onChange={event => setItemSearch(event.target.value)} />
              <select aria-label="执行状态" value={itemState} onChange={event => setItemState(event.target.value)}><option value="">全部执行状态</option>{["SUCCEEDED", "FAILED", "UNKNOWN", "UNSENT", "SKIPPED"].map(state => <option key={state}>{state}</option>)}</select>
              <select aria-label="送达状态" value={deliveryState} onChange={event => setDeliveryState(event.target.value)}><option value="">全部送达状态</option>{["NOT_APPLICABLE", "NOT_VERIFIED", "UNKNOWN", "DELIVERED", "DELIVERY_FAILED"].map(state => <option key={state}>{state}</option>)}</select>
              <Badge>{filteredResults.length}/{resultPages.rows.length} 已加载明细</Badge></div>
            <div className="result-table">
              <div className="result-row result-row--run result-row--header"><span>Item</span><span>执行及送达状态</span><span>Attempts</span><span>Provider</span><span>Completed</span></div>
              {filteredResults.map((result) => <div className="result-row result-row--run" key={result.itemId}>
                <span><strong>{result.itemId}</strong><small>{result.externalRequestId || "no external id"}</small></span>
                <span><RunItemDelivery result={result} dryRun={selected.dryRun} />
                  {canCheckReceipt && !selected.dryRun && ["CANCELLED","SUCCEEDED","PARTIAL","FAILED"].includes(selected.state)
                    && result.providerCode === "ALIYUN_OK" && result.receiptReference && !["DELIVERED","DELIVERY_FAILED"].includes(result.deliveryStatus ?? "")
                    ? <Button variant="ghost" disabled={!canWrite || Boolean(commandBusy)} onClick={() => void checkReceipt(result)}>查询短信回执</Button> : null}</span>
                <span>{result.attempts}</span><span>{result.providerCode || "—"}</span><span>{formatTime(result.completedAt)}</span>
              </div>)}
              {!resultsLoading && filteredResults.length === 0 ? <div className="result-empty">{resultPages.rows.length ? "已加载的明细中没有符合筛选条件的条目，可加载更多。" : "运行产生结果后会在这里逐项显示。"}</div> : null}
            </div>
            {resultsCursor ? <div className="load-more-row"><Button variant="ghost" disabled={resultsLoading} onClick={() => void resultPages.loadMore()}>{resultsLoading ? "加载中…" : "加载更多"}</Button></div> : null}
            <div className="artifact-section">
              <div className="artifact-heading"><div><h3>Artifacts</h3><p>本地文件存储 · SHA-256 校验 · 默认保留 24 小时</p></div><Badge tone="info">{artifacts.length}</Badge></div>
              {artifactsLoading ? <div className="loading-row"><Spinner />正在加载导出文件…</div> : null}
              {!artifactsLoading && artifacts.length === 0 ? <div className="artifact-empty">运行结束后可生成脱敏的 Item Results CSV。</div> : null}
              <div className="artifact-list">{artifacts.map((artifact) => <article key={artifact.id}>
                <span className="artifact-file-icon">CSV</span>
                <span><strong>{artifact.originalName}</strong><small>{formatBytes(artifact.size)} · SHA {artifact.sha256.slice(0, 12)}… · {formatTime(artifact.expiresAt)} 过期</small></span>
                <Badge tone={artifact.state === "READY" ? "success" : artifact.state === "FAILED" ? "danger" : "neutral"}>{artifact.state}</Badge>
                {artifact.state === "READY" ? <Button disabled={Boolean(downloadBusy)} onClick={() => void downloadArtifact(artifact)}>{downloadBusy === artifact.id ? "下载中…" : "下载"}</Button> : null}
              </article>)}</div>
            </div>
            <div className="event-heading"><div><h3>事件流</h3><p>SSE 实时订阅 · 断线后按 Last-Event-ID 回放</p></div><Badge tone="info">{events.length} events</Badge></div>
            <div className="event-timeline">
              {events.length === 0 ? <div className="response-placeholder"><Icon name="pulse" /><p>等待运行事件…</p></div> : events.map((event) => <article key={`${event.id}:${event.type}`}><span>{event.id}</span><div><strong>{event.type}</strong><pre>{prettyBody(event.data)}</pre></div></article>)}
            </div>
          </> : <EmptyState icon={<Icon name="pulse" />} title={pinnedId ? (pinned.loading ? "正在加载指定运行" : "指定运行暂不可用") : "选择一次运行"} description={pinned.error || "这里会显示状态、计数和可重放事件。"} />}
        </section>
      </div>
    </div>
  );
}
