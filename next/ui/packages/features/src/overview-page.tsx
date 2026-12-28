import { useEffect, useState } from "react";
import "./p2-resource.css";
import { type Agent, type ProviderSummary, type SystemInfo, type RunOverview, type WePushClient } from "@wepush-next/api-client";
import { Badge, Button, EmptyState } from "@wepush-next/ui";
import { PortableLifecyclePanel } from "./portable-lifecycle";
import { type PageId } from "./navigation";
import { LocalServiceSetup } from "./local-service-setup";
import { PracticePanel } from "./practice-panel";
import { PanelHeader, shortId, formatTime, runTone, Icon } from "./feature-shared";

export interface OverviewProps {
  client: WePushClient;
  canWrite: boolean;
  system?: SystemInfo;
  providers: ProviderSummary[];
  agents: Agent[];
  overview?: RunOverview;
  workspaceId: string;
  loading: boolean;
  error?: string;
  onRefresh: () => void;
  onNavigate: (page: PageId) => void;
  onOpenRun?: (id: string) => void;
  isLocalConnection?: boolean;
}

export function Overview({ client, canWrite, system, providers, agents, overview, workspaceId, loading, error, onRefresh, onNavigate, onOpenRun, isLocalConnection = true }: OverviewProps) {
  const [practiceOverride, setPracticeOverride] = useState<boolean>();
  useEffect(() => { setPracticeOverride(undefined); }, [workspaceId]);
  const canCreate = canWrite && Boolean(system) && !error;
  const practiceOpen = practiceOverride ?? !(overview && overview.totalRuns > 0);
  const openRun = (id: string) => onOpenRun ? onOpenRun(id) : onNavigate("runs");
  return (
    <div className="page page--overview">
      <section className="page-heading">
        <div><p className="eyebrow">{workspaceId}</p><h2>开始使用 WePush Next</h2><p>配置消息通道，创建发送任务，并在一个工作台中观察执行情况。</p></div>
        {canCreate ? <Button variant="primary" onClick={() => onNavigate("wizard")}><span>＋</span> 新建推送</Button> : <Badge tone="neutral">{system && !error ? "只读" : "未连接"}</Badge>}
      </section>

      {error ? (
        <div className="connection-banner" role="alert">
          <div className="banner-icon">!</div>
          <div><strong>无法连接或访问 Service</strong><p>{error}。{isLocalConnection ? "请检查本机 Service 是否运行、连接地址与 API Token。" : "请检查远端 Service 的 HTTPS 地址、网络和 API Token。"} 遇到 401 请检查 Token；403 请核对 Workspace 角色。</p></div>
          <Button onClick={onRefresh}>重新连接</Button>
        </div>
      ) : null}


      {error && isLocalConnection ? <><LocalServiceSetup onChanged={onRefresh} /><PortableLifecyclePanel onChanged={onRefresh} /></> : null}
      <section className="metric-grid" aria-label="系统概况">
        <MetricCard label="Service" value={loading ? "—" : system ? "运行中" : "离线"} detail={system ? `${system.mode} · ${system.version}` : "等待连接"} tone={system ? "success" : "neutral"} onClick={() => onNavigate("settings")} />
        <MetricCard label="Providers" value={loading ? "—" : String(providers.length)} detail={providers.length ? `${providers[0]?.displayName ?? ""} 已就绪` : "尚未发现 Provider"} onClick={() => onNavigate("providers")} />
        <MetricCard label="活动 Runs" value={loading ? "—" : String(overview?.activeRuns ?? 0)} detail={`${overview?.totalRuns ?? 0} 次总运行`} onClick={() => onNavigate("runs")} />
        <MetricCard label="Agents" value={loading ? "—" : String(agents.length)} detail={`${agents.filter((agent) => agent.status === "ONLINE").length} online · ${agents.reduce((sum, agent) => sum + agent.activeRuns, 0)} active runs`} tone="info" onClick={() => onNavigate("agents")} />
      </section>

      <section className="overview-practice" aria-label="安全演练入口">
        <button type="button" className="overview-practice-toggle" aria-expanded={practiceOpen} aria-controls="overview-practice-content" onClick={() => setPracticeOverride(!practiceOpen)}><span>三分钟安全演练</span><span>{practiceOpen ? "收起 ▴" : "展开 ▾"}</span></button>
        <div id="overview-practice-content" hidden={!practiceOpen}><PracticePanel key={workspaceId} client={client} workspaceId={workspaceId} providers={providers} canWrite={canWrite} connected={Boolean(system) && !error} onOpenRuns={() => onNavigate("runs")} /></div>
      </section>

      <div className="dashboard-grid">
        <section className="panel activity-panel">
          <PanelHeader title="运行情况" description="最近 14 天" action={<button type="button" className="text-button" onClick={() => onNavigate("runs")}>查看全部 <span>→</span></button>} />
          <div className="activity-summary"><strong>{overview?.totalRuns ?? 0}</strong><span>次运行</span><span className="delta neutral">成功 {overview?.succeededRuns ?? 0} · 问题 {overview?.problemRuns ?? 0}</span></div>
          <RunTrend trend={overview?.trend ?? []} />
          <div className="chart-legend"><span><i className="legend-dot success" />成功 {overview?.succeededRuns ?? 0}</span><span><i className="legend-dot danger" />问题 {overview?.problemRuns ?? 0}</span></div>
        </section>

        <section className="panel quick-start-panel">
          <PanelHeader title="快速开始" description="也可通过高级模式逐项配置资源" action={canCreate ? <Button variant="ghost" onClick={() => onNavigate("wizard")}>打开向导</Button> : undefined} />
          <ol className="step-list">
            <Step number="01" title="配置发送账号" detail={providers.length ? `已发现 ${providers.length} 个渠道 · 配置所需账号` : "配置 API 端点和凭据"} onClick={() => onNavigate("providers")} />
            <Step number="02" title="创建消息模板" detail="定义内容与变量" onClick={() => onNavigate("messages")} />
            <Step number="03" title="导入受众" detail="添加第一批收件人" onClick={() => onNavigate("audiences")} />
            <Step done={Boolean(overview?.totalRuns)} number="04" title="发起运行" detail="Dry Run 后正式发送" onClick={() => onNavigate("jobs")} />
          </ol>
        </section>
      </div>

      <section className="panel recent-panel">
        <PanelHeader title="最近运行" description="任务执行历史与实时状态" action={<Button variant="ghost" onClick={() => onNavigate("runs")}>运行中心</Button>} />
        {overview?.recent.length ? <div className="resource-card-list">{overview.recent.map((run) => <button className="overview-run-row" key={run.id} type="button" aria-label={`查看运行 ${run.jobName} ${run.id}`} onClick={() => openRun(run.id)}><span className="resource-card-icon"><Icon name="pulse" /></span><span className="overview-run-info"><strong>{run.jobName}</strong><small>{formatTime(run.createdAt)} · {run.counters.total} 条</small><code>{shortId(run.id)}</code></span><Badge tone={runTone(run.state)}>{run.state}</Badge></button>)}</div> : <EmptyState icon={<Icon name="pulse" />} title="还没有运行记录" description="使用新建推送向导完成第一次 Dry Run，也可分别配置资源。" action={canCreate ? <Button onClick={() => onNavigate("wizard")}>开始第一条推送</Button> : undefined} />}
      </section>
    </div>
  );
}

export function MetricCard({ label, value, detail, tone = "neutral", onClick }: { label: string; value: string; detail: string; tone?: "neutral" | "success" | "info"; onClick?: () => void }) {
  const content = <><div className="metric-card__top"><span>{label}</span><i className={`metric-status metric-status--${tone}`} /></div><strong>{value}</strong><p>{detail}</p></>;
  return onClick ? <button type="button" className="metric-card metric-card--link" onClick={onClick}>{content}</button> : <article className="metric-card">{content}</article>;
}

export function Step({ number, title, detail, done = false, onClick }: { number: string; title: string; detail: string; done?: boolean; onClick: () => void }) {
  return <li><button type="button" onClick={onClick}><span className={done ? "step-number step-number--done" : "step-number"}>{done ? "✓" : number}</span><span><strong>{title}</strong><small>{detail}</small></span><span className="step-arrow">→</span></button></li>;
}

export function RunTrend({ trend }: { trend: RunOverview["trend"] }) {
  const hasRuns = trend.some((point) => point.total > 0);
  const maximum = Math.max(1, ...trend.map((point) => point.total));
  const points = (kind: "succeeded" | "problem") => trend.map((point, index) =>
    `${trend.length === 1 ? 320 : index * 640 / (trend.length - 1)},${105 - point[kind] / maximum * 90}`).join(" ");
  const labels = trend.map((point, index) => ({ point, index })).filter(({ index }) => index === 0 || index === trend.length - 1 || index % 4 === 0);
  return <div className="chart-empty" aria-label="最近 14 天运行趋势">
    <div className="chart-grid-lines" aria-hidden="true"><i /><i /><i /><i /></div>
    {hasRuns ? <svg viewBox="0 0 640 120" preserveAspectRatio="none" role="img" aria-label="每日成功和问题运行数">
      <polyline points={points("succeeded")} fill="none" stroke="var(--wp-success)" strokeWidth="2" vectorEffect="non-scaling-stroke" />
      <polyline points={points("problem")} fill="none" stroke="var(--wp-danger)" strokeWidth="2" vectorEffect="non-scaling-stroke" />
      {trend.flatMap((point, index) => (["succeeded", "problem"] as const).filter((kind) => point[kind] > 0).map((kind) =>
        <circle key={point.day + kind} cx={trend.length === 1 ? 320 : index * 640 / (trend.length - 1)}
          cy={105 - point[kind] / maximum * 90} r="3" fill={kind === "succeeded" ? "var(--wp-success)" : "var(--wp-danger)"}>
          <title>{point.day}：成功 {point.succeeded}，问题 {point.problem}</title></circle>))}
    </svg> : <div className="chart-no-data">最近 14 天暂无运行记录</div>}
    <div className="chart-labels">{labels.map(({ point, index }) => <span key={point.day}
      data-edge={trend.length === 1 ? undefined : index === 0 ? "start" : index === trend.length - 1 ? "end" : undefined}
      style={{ left: `${trend.length === 1 ? 50 : index * 100 / (trend.length - 1)}%` }}>{point.day.slice(5)}</span>)}</div>
  </div>;
}
