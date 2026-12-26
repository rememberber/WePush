import { useCallback, useEffect, useState } from "react";
import { type Artifact, type Run, type RunItemResult, WePushClient } from "@wepush-next/api-client";
import { Badge, Button, EmptyState, Spinner } from "@wepush-next/ui";
import { type PageId } from "./navigation";
import { RunItemDelivery } from "./run-item-delivery";
import { prettyBody, shortId, formatTime, formatBytes, downloadBlob, runTone, Icon } from "./feature-shared";

export interface VisibleRunEvent {
  id: string;
  type: string;
  data: string;
}

export function RunsPage({ client, workspaceId, onNavigate }: { client: WePushClient; workspaceId: string; onNavigate: (page: PageId) => void }) {
  const [runs, setRuns] = useState<Run[]>([]);
  const [selectedId, setSelectedId] = useState<string>();
  const [events, setEvents] = useState<VisibleRunEvent[]>([]);
  const [results, setResults] = useState<RunItemResult[]>([]);
  const [resultsCursor, setResultsCursor] = useState<string>();
  const [runsCursor, setRunsCursor] = useState<string>();
  const [runSearch, setRunSearch] = useState("");
  const [runStatus, setRunStatus] = useState("");
  const [resultsLoading, setResultsLoading] = useState(false);
  const [artifacts, setArtifacts] = useState<Artifact[]>([]);
  const [artifactsLoading, setArtifactsLoading] = useState(false);
  const [exportBusy, setExportBusy] = useState(false);
  const [downloadBusy, setDownloadBusy] = useState<string>();
  const [commandBusy, setCommandBusy] = useState<string>();
  const [commandError, setCommandError] = useState<string>();
  const [concurrency, setConcurrency] = useState(8);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string>();
  const [retryConfirmation, setRetryConfirmation] = useState<import("@wepush-next/api-client").RetryConfirmation>();
  const selected = runs.find((run) => run.id === selectedId) ?? runs[0];

  const refreshRuns = useCallback(async (append = false) => {
    try {
      const page = await client.runPage({ cursor: append ? runsCursor : undefined,
        name: runSearch || undefined, status: runStatus || undefined }, workspaceId);
      setRuns((current) => append ? [...current, ...page.items] : page.items);
      setRunsCursor(page.page.nextCursor);
      setSelectedId((current) => current ?? page.items[0]?.id);
      setError(undefined);
    } catch (nextError) {
      setError(nextError instanceof Error ? nextError.message : "运行记录加载失败");
    } finally {
      setLoading(false);
    }
  }, [client, runSearch, runStatus, runsCursor, workspaceId]);

  useEffect(() => {
    void refreshRuns();
    const timer = window.setInterval(() => void refreshRuns(), 1_500);
    return () => window.clearInterval(timer);
  }, [refreshRuns]);

  const refreshResults = useCallback(async () => {
    if (!selectedId) { setResults([]); setResultsCursor(undefined); return; }
    setResultsLoading(true);
    try {
      const page = await client.runItems(selectedId, undefined, 100, workspaceId);
      setResults(page.items);
      setResultsCursor(page.page.nextCursor);
    } catch (nextError) {
      setCommandError(nextError instanceof Error ? nextError.message : "Item Result 加载失败");
    } finally {
      setResultsLoading(false);
    }
  }, [client, selectedId, workspaceId]);

  useEffect(() => {
    void refreshResults();
    const timer = window.setInterval(() => void refreshResults(), 1_500);
    return () => window.clearInterval(timer);
  }, [refreshResults]);

  const refreshArtifacts = useCallback(async () => {
    if (!selectedId) { setArtifacts([]); return; }
    setArtifactsLoading(true);
    try {
      setArtifacts(await client.runArtifacts(selectedId, workspaceId));
    } catch (nextError) {
      setCommandError(nextError instanceof Error ? nextError.message : "Artifact 加载失败");
    } finally {
      setArtifactsLoading(false);
    }
  }, [client, selectedId, workspaceId]);

  useEffect(() => {
    void refreshArtifacts();
  }, [refreshArtifacts]);

  useEffect(() => {
    if (!selected?.id) return;
    setEvents([]);
    const controller = new AbortController();
    let lastSequence = "";
    void (async () => {
      while (!controller.signal.aborted) {
        try {
          lastSequence = await client.streamRunEvents(selected.id, lastSequence, (event) => {
            setEvents((current) => [...current, event].slice(-200));
            void refreshRuns();
          }, workspaceId, controller.signal);
        } catch (problem) {
          if (controller.signal.aborted) return;
          await new Promise((resolve) => window.setTimeout(resolve, 1_000));
        }
      }
    })();
    return () => controller.abort();
  }, [client, refreshRuns, selected?.id, workspaceId]);

  async function loadMoreResults() {
    if (!selected?.id || !resultsCursor) return;
    setResultsLoading(true);
    try {
      const page = await client.runItems(selected.id, resultsCursor, 100, workspaceId);
      setResults((current) => [...current, ...page.items]);
      setResultsCursor(page.page.nextCursor);
    } catch (nextError) {
      setCommandError(nextError instanceof Error ? nextError.message : "下一页加载失败");
    } finally {
      setResultsLoading(false);
    }
  }

  async function issueCommand(type: "pause" | "resume" | "cancel" | "concurrency") {
    if (!selected) return;
    setCommandBusy(type); setCommandError(undefined);
    try {
      const key = crypto.randomUUID();
      if (type === "pause") await client.pauseRun(selected.id, key, workspaceId);
      if (type === "resume") await client.resumeRun(selected.id, key, workspaceId);
      if (type === "cancel") await client.cancelRun(selected.id, "web-ui", key, workspaceId);
      if (type === "concurrency") await client.changeRunConcurrency(selected.id, concurrency, key, workspaceId);
      await refreshRuns();
    } catch (nextError) {
      setCommandError(nextError instanceof Error ? nextError.message : "运行命令失败");
    } finally {
      setCommandBusy(undefined);
    }
  }

  async function createResultExport() {
    if (!selected) return;
    setExportBusy(true); setCommandError(undefined);
    try {
      await client.createResultExport(selected.id, workspaceId);
      await refreshArtifacts();
    } catch (nextError) {
      setCommandError(nextError instanceof Error ? nextError.message : "结果导出失败");
    } finally {
      setExportBusy(false);
    }
  }

  async function downloadArtifact(artifact: Artifact) {
    setDownloadBusy(artifact.id); setCommandError(undefined);
    try {
      const blob = await client.downloadArtifact(artifact.id, workspaceId);
      downloadBlob(blob, artifact.originalName);
    } catch (nextError) {
      setCommandError(nextError instanceof Error ? nextError.message : "Artifact 下载失败");
    } finally {
      setDownloadBusy(undefined);
    }
  }

  async function prepareRetry() {
    if (!selected) return;
    try { setRetryConfirmation(await client.confirmRetry(selected.id,
      ["FAILED", "UNKNOWN", "UNSENT"], workspaceId)); }
    catch (nextError) { setCommandError(nextError instanceof Error ? nextError.message : "重发预览失败"); }
  }

  async function retryFailedItems() {
    if (!retryConfirmation) return; setCommandBusy("retry");
    try {
      const created = await client.retryRun(retryConfirmation.sourceRunId, retryConfirmation.states,
        retryConfirmation.confirmationToken, crypto.randomUUID(), workspaceId);
      setRetryConfirmation(undefined); await refreshRuns(); setSelectedId(created.id);
    } catch (nextError) { setCommandError(nextError instanceof Error ? nextError.message : "重发创建失败"); }
    finally { setCommandBusy(undefined); }
  }

  return (
    <div className="page runs-page">
      <section className="page-heading page-heading--compact">
        <div><p className="eyebrow">EXECUTION OBSERVABILITY</p><h2>运行中心</h2><p>查看运行快照、实时状态、渠道受理结果与可重放事件。</p></div>
        <Button variant="primary" onClick={() => onNavigate("jobs")}>＋ 发起运行</Button>
      </section>
      {error ? <div className="connection-banner"><div className="banner-icon">!</div><div><strong>运行数据暂不可用</strong><p>{error}</p></div><Button onClick={() => void refreshRuns()}>重试</Button></div> : null}
      <div className="runs-layout">
        <section className="panel runs-list-panel">
          <div className="list-toolbar"><strong>最近运行</strong><Badge>{runs.length}</Badge><input placeholder="任务名" value={runSearch} onChange={(event) => setRunSearch(event.target.value)} /><select value={runStatus} onChange={(event) => setRunStatus(event.target.value)}><option value="">全部状态</option>{["PENDING", "RUNNING", "PAUSED", "SUCCEEDED", "PARTIAL", "FAILED", "CANCELLED"].map((state) => <option key={state}>{state}</option>)}</select><Button variant="ghost" onClick={() => void refreshRuns()}>筛选</Button></div>
          {loading ? <div className="loading-row"><Spinner />正在加载运行…</div> : null}
          {!loading && runs.length === 0 ? <EmptyState icon={<Icon name="pulse" />} title="还没有运行" description="创建 Job 后先发起一次 Dry Run 验证完整链路。" action={<Button onClick={() => onNavigate("jobs")}>创建任务</Button>} /> : null}
          {runs.map((run) => <button type="button" key={run.id} className={selected?.id === run.id ? "run-list-item run-list-item--active" : "run-list-item"} onClick={() => setSelectedId(run.id)}>
            <span className={`run-state-dot run-state-dot--${run.state.toLowerCase()}`} />
            <span><strong>{run.dryRun ? "Dry Run" : "Run"} · {shortId(run.id)}</strong><small>{formatTime(run.createdAt)} · {run.counters.total} items</small></span>
            <Badge tone={runTone(run.state)}>{run.state}</Badge>
          </button>)}
          {runsCursor ? <div className="load-more-row"><Button variant="ghost" onClick={() => void refreshRuns(true)}>加载更多 Runs</Button></div> : null}
        </section>
        <section className="panel run-detail-panel">
          {selected ? <>
            <div className="run-detail-heading"><div><p className="eyebrow">{selected.dryRun ? "DRY RUN" : selected.sourceRunId ? "RETRY RUN" : "LIVE RUN"}</p><h3>{selected.id}</h3><p>{selected.jobName} · {selected.sourceRunId ? `source ${selected.sourceRunId}` : selected.jobId}</p></div><Badge tone={runTone(selected.state)}>{selected.state}</Badge></div>
            <div className="run-command-bar">
              {selected.state === "RUNNING" ? <Button disabled={Boolean(commandBusy)} onClick={() => void issueCommand("pause")}>暂停</Button> : null}
              {selected.state === "PAUSED" ? <Button disabled={Boolean(commandBusy)} onClick={() => void issueCommand("resume")}>恢复</Button> : null}
              {["RUNNING", "PAUSED"].includes(selected.state) ? <><label><span>并发</span><input type="number" min={1} max={256} value={concurrency} onChange={(event) => setConcurrency(Number(event.target.value))} /></label><Button disabled={Boolean(commandBusy)} onClick={() => void issueCommand("concurrency")}>应用</Button></> : null}
              {["PENDING", "RUNNING", "PAUSED", "RECOVERING"].includes(selected.state) ? <Button variant="ghost" disabled={Boolean(commandBusy)} onClick={() => void issueCommand("cancel")}>取消运行</Button> : null}
              {["CANCELLED", "SUCCEEDED", "PARTIAL", "FAILED"].includes(selected.state) && (selected.counters.failed + selected.counters.unknown + selected.counters.unsent > 0) ? <Button variant="primary" disabled={Boolean(commandBusy)} onClick={() => void prepareRetry()}>重发失败项</Button> : null}
              {commandBusy ? <span><Spinner />正在提交 {commandBusy}…</span> : null}
            </div>
            {commandError ? <div className="inline-error">{commandError}</div> : null}
            {retryConfirmation ? <div className="live-confirmation"><h3>重发确认</h3><p>来源 Run: {retryConfirmation.sourceRunId}</p><p>状态: {retryConfirmation.states.join(", ")}</p><p>将创建关联的新 Run，共 {retryConfirmation.itemCount} 个 Item。</p><div className="form-actions"><Button variant="primary" onClick={() => void retryFailedItems()}>确认重发</Button><Button onClick={() => setRetryConfirmation(undefined)}>取消</Button></div></div> : null}
            <div className="run-counter-grid">
              {Object.entries(selected.counters).map(([name, value]) => <div key={name}><span>{name}</span><strong>{value}</strong></div>)}
            </div>
            <div className="event-heading result-heading"><div><h3>Item Results</h3><p>持久化明细 · 渠道受理不代表最终送达</p></div><div className="heading-actions"><Badge tone="neutral">{results.length} loaded</Badge>{["CANCELLED", "SUCCEEDED", "PARTIAL", "FAILED"].includes(selected.state) ? <Button variant="ghost" disabled={exportBusy} onClick={() => void createResultExport()}>{exportBusy ? "生成中…" : "导出 CSV"}</Button> : null}</div></div>
            <div className="result-table">
              <div className="result-row result-row--run result-row--header"><span>Item</span><span>执行及送达状态</span><span>Attempts</span><span>Provider</span><span>Completed</span></div>
              {results.map((result) => <div className="result-row result-row--run" key={result.itemId}>
                <span><strong>{result.itemId}</strong><small>{result.externalRequestId || "no external id"}</small></span>
                <RunItemDelivery result={result} dryRun={selected.dryRun} />
                <span>{result.attempts}</span><span>{result.providerCode || "—"}</span><span>{formatTime(result.completedAt)}</span>
              </div>)}
              {!resultsLoading && results.length === 0 ? <div className="result-empty">运行产生结果后会在这里逐项显示。</div> : null}
            </div>
            {resultsCursor ? <div className="load-more-row"><Button variant="ghost" disabled={resultsLoading} onClick={() => void loadMoreResults()}>{resultsLoading ? "加载中…" : "加载更多"}</Button></div> : null}
            <div className="artifact-section">
              <div className="artifact-heading"><div><h3>Artifacts</h3><p>本地文件存储 · SHA-256 校验 · 默认保留 24 小时</p></div><Badge tone="info">{artifacts.length}</Badge></div>
              {artifactsLoading ? <div className="loading-row"><Spinner />正在加载导出文件…</div> : null}
              {!artifactsLoading && artifacts.length === 0 ? <div className="artifact-empty">运行结束后可生成脱敏的 Item Results CSV。</div> : null}
              <div className="artifact-list">{artifacts.map((artifact) => <article key={artifact.id}>
                <span className="artifact-file-icon">CSV</span>
                <span><strong>{artifact.originalName}</strong><small>{formatBytes(artifact.size)} · SHA {artifact.sha256.slice(0, 12)}… · {formatTime(artifact.expiresAt)} 过期</small></span>
                <Badge tone={artifact.state === "READY" ? "success" : artifact.state === "FAILED" ? "danger" : "neutral"}>{artifact.state}</Badge>
                {artifact.state === "READY" ? <Button disabled={downloadBusy === artifact.id} onClick={() => void downloadArtifact(artifact)}>{downloadBusy === artifact.id ? "下载中…" : "下载"}</Button> : null}
              </article>)}</div>
            </div>
            <div className="event-heading"><div><h3>事件流</h3><p>SSE 实时订阅 · 断线后按 Last-Event-ID 回放</p></div><Badge tone="info">{events.length} events</Badge></div>
            <div className="event-timeline">
              {events.length === 0 ? <div className="response-placeholder"><Icon name="pulse" /><p>等待运行事件…</p></div> : events.map((event) => <article key={`${event.id}:${event.type}`}><span>{event.id}</span><div><strong>{event.type}</strong><pre>{prettyBody(event.data)}</pre></div></article>)}
            </div>
          </> : <EmptyState icon={<Icon name="pulse" />} title="选择一次运行" description="这里会显示状态、计数和可重放事件。" />}
        </section>
      </div>
    </div>
  );
}
