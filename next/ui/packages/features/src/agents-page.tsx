import { useCallback, useEffect, useState } from "react";
import { type Agent, WePushClient } from "@wepush-next/api-client";
import { Badge, Button, EmptyState, Spinner } from "@wepush-next/ui";
import { MetricCard } from "./overview-page";
import { agentTone, formatTime, Icon } from "./feature-shared";

export function AgentsPage({ client }: { client: WePushClient }) {
  const [agents, setAgents] = useState<Agent[]>([]);
  const [selectedId, setSelectedId] = useState<string>();
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string>();
  const selected = agents.find((agent) => agent.id === selectedId) ?? agents[0];

  const refresh = useCallback(async () => {
    try {
      const nextAgents = await client.agents();
      setAgents(nextAgents);
      setSelectedId((current) => current ?? nextAgents[0]?.id);
      setError(undefined);
    } catch (nextError) {
      setError(nextError instanceof Error ? nextError.message : "Agent 状态加载失败");
    } finally {
      setLoading(false);
    }
  }, [client]);

  useEffect(() => {
    void refresh();
    const timer = window.setInterval(() => void refresh(), 3_000);
    return () => window.clearInterval(timer);
  }, [refresh]);

  const online = agents.filter((agent) => agent.status === "ONLINE").length;
  const maximumRuns = agents.reduce((sum, agent) => sum + agent.maximumRuns, 0);
  const activeRuns = agents.reduce((sum, agent) => sum + agent.activeRuns, 0);

  return (
    <div className="page agents-page">
      <section className="page-heading page-heading--compact">
        <div><p className="eyebrow">DISTRIBUTED EXECUTION</p><h2>Agents</h2><p>观察 gRPC 长连接、心跳、执行容量以及每个节点提供的 Provider 能力。</p></div>
        <Button onClick={() => void refresh()}>刷新状态</Button>
      </section>
      {error ? <div className="connection-banner"><div className="banner-icon">!</div><div><strong>Agent 状态暂不可用</strong><p>{error}</p></div><Button onClick={() => void refresh()}>重试</Button></div> : null}
      <section className="metric-grid">
        <MetricCard label="Registered" value={loading ? "—" : String(agents.length)} detail="保留离线节点记录" />
        <MetricCard label="Online" value={loading ? "—" : String(online)} detail="最近心跳正常" tone="success" />
        <MetricCard label="Capacity" value={loading ? "—" : String(maximumRuns)} detail="最大并发 Run" tone="info" />
        <MetricCard label="Active" value={loading ? "—" : String(activeRuns)} detail={`${Math.max(0, maximumRuns - activeRuns)} slots available`} />
      </section>
      <div className="agents-layout">
        <section className="panel agent-list-panel">
          <div className="list-toolbar"><strong>执行节点</strong><Badge>{agents.length}</Badge></div>
          {loading ? <div className="loading-row"><Spinner />正在读取 Agent 注册表…</div> : null}
          {!loading && agents.length === 0 ? <EmptyState icon={<Icon name="agent" />} title="还没有 Agent" description="启动 wepush-next-agent，并让它连接 Service 的 19090 gRPC 端口。" /> : null}
          {agents.map((agent) => <button type="button" key={agent.id} className={selected?.id === agent.id ? "agent-list-item agent-list-item--active" : "agent-list-item"} onClick={() => setSelectedId(agent.id)}>
            <span className={`status-dot ${agent.status === "ONLINE" ? "status-dot--online" : ""}`} />
            <span><strong>{agent.id}</strong><small>{agent.operatingSystem} · {agent.architecture} · last seen {formatTime(agent.lastSeenAt)}</small></span>
            <Badge tone={agentTone(agent.status)}>{agent.status}</Badge>
          </button>)}
        </section>
        <section className="panel agent-detail-panel">
          {selected ? <>
            <div className="agent-detail-heading"><div><p className="eyebrow">AGENT SESSION</p><h3>{selected.id}</h3><p>{selected.sessionId}</p></div><Badge tone={agentTone(selected.status)}>{selected.status}</Badge></div>
            <div className="agent-capacity">
              <div><span>Active runs</span><strong>{selected.activeRuns}</strong></div>
              <div><span>Available</span><strong>{selected.availableRuns}</strong></div>
              <div><span>Maximum</span><strong>{selected.maximumRuns}</strong></div>
              <div><span>Protocol</span><strong>v{selected.protocolVersion}</strong></div>
            </div>
            <div className="agent-progress"><span style={{ width: `${selected.maximumRuns ? Math.min(100, selected.activeRuns / selected.maximumRuns * 100) : 0}%` }} /></div>
            <div className="agent-metadata">
              <span><small>Agent version</small><strong>{selected.agentVersion}</strong></span>
              <span><small>Runtime</small><strong>Java {selected.javaVersion}</strong></span>
              <span><small>Connected</small><strong>{formatTime(selected.connectedAt)}</strong></span>
              <span><small>Last heartbeat</small><strong>{formatTime(selected.lastSeenAt)}</strong></span>
              <span><small>Agent sequence</small><strong>{selected.lastAgentSequence}</strong></span>
              <span><small>Service sequence</small><strong>{selected.lastServiceSequence}</strong></span>
            </div>
            <div className="event-heading"><div><h3>Provider capabilities</h3><p>该 Agent 可实际装载和执行的 Provider 版本</p></div><Badge tone="info">{selected.providers.length}</Badge></div>
            <div className="agent-provider-list">{selected.providers.map((provider) => <article key={`${provider.providerId}:${provider.implementationVersion}`}>
              <span className="provider-logo">{provider.providerId.slice(0, 1).toUpperCase()}</span>
              <span><strong>{provider.providerId}</strong><small>v{provider.implementationVersion} · SPI {provider.spiMajor}</small></span>
              <span><small>并发</small><strong>{provider.maximumConcurrency}</strong></span>
            </article>)}</div>
          </> : <EmptyState icon={<Icon name="agent" />} title="选择一个 Agent" description="会话与容量详情会显示在这里。" />}
        </section>
      </div>
    </div>
  );
}
