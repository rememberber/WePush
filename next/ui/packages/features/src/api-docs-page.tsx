import { useEffect, useState } from "react";
import { type DebugResponse, WePushClient } from "@wepush-next/api-client";
import { Badge, Button } from "@wepush-next/ui";
import { prettyBody, Icon } from "./feature-shared";

export interface ApiEndpoint {
  method: "GET" | "POST" | "PUT" | "PATCH" | "DELETE";
  path: string;
  title: string;
  description: string;
  exampleBody?: string;
}

export const apiEndpoints: ApiEndpoint[] = [
  { method: "GET", path: "/actuator/health", title: "Health", description: "检查 Service 是否可用" },
  { method: "GET", path: "/api/v1/system/info", title: "System info", description: "读取产品版本、模式与服务器时间" },
  { method: "GET", path: "/api/v1/providers", title: "List providers", description: "返回当前进程发现的 Provider 清单" },
  { method: "GET", path: "/api/v1/agents", title: "List agents", description: "读取 Agent 会话、容量、心跳和 Provider 能力" },
  { method: "GET", path: "/api/v1/workspaces/ws_default/accounts", title: "List accounts", description: "读取当前工作区的 Provider 账号" },
  { method: "GET", path: "/api/v1/workspaces/ws_default/messages", title: "List messages", description: "读取消息模板及当前不可变修订" },
  { method: "GET", path: "/api/v1/workspaces/ws_default/audiences", title: "List audiences", description: "读取受众及当前快照元数据" },
  { method: "GET", path: "/api/v1/workspaces/ws_default/jobs", title: "List jobs", description: "读取任务组合与执行策略" },
  { method: "GET", path: "/api/v1/workspaces/ws_default/runs", title: "List runs", description: "读取执行状态和结果计数" },
  { method: "GET", path: "/api/v1/workspaces/ws_default/schedules", title: "List schedules", description: "读取 Cron 调度定义" },
  { method: "POST", path: "/api/v1/workspaces/ws_default/schedules", title: "Create schedule", description: "为任务创建数据库幂等调度", exampleBody: '{\n  "name": "Daily",\n  "jobId": "job_id",\n  "cronExpression": "0 0 9 * * *",\n  "timezone": "Asia/Shanghai",\n  "misfirePolicy": "FIRE_ONCE",\n  "enabled": true\n}' },
  { method: "GET", path: "/api/v1/workspaces/ws_default/audit-events", title: "Audit events", description: "读取工作区审计日志" },
  { method: "POST", path: "/api/v1/workspaces/ws_default/agent-enrollment-tokens", title: "Create enrollment token", description: "为当前 Workspace 签发一次性 Agent 注册令牌", exampleBody: '{\n  "name": "new-agent",\n  "ttl": "PT15M"\n}' },
];

export function ApiDocsPage({ client }: { client: WePushClient }) {
  const [selected, setSelected] = useState<ApiEndpoint>(apiEndpoints[1] ?? apiEndpoints[0]!);
  const [response, setResponse] = useState<DebugResponse>();
  const [running, setRunning] = useState(false);
  const [openApi, setOpenApi] = useState<string>();
  const [requestPath, setRequestPath] = useState(selected.path);
  const [requestBody, setRequestBody] = useState(selected.exampleBody ?? "");

  useEffect(() => {
    const controller = new AbortController();
    void client.openApi(controller.signal).then(setOpenApi).catch(() => setOpenApi(undefined));
    return () => controller.abort();
  }, [client]);

  async function execute() {
    if (selected.method !== "GET" && !window.confirm(
      `确认以 ${selected.method} 调用 ${requestPath}？写操作将按当前身份执行并进入服务端审计。`,
    )) return;
    setRunning(true);
    try {
      if (requestBody.trim()) JSON.parse(requestBody);
      setResponse(await client.debugRequest(requestPath, selected.method, requestBody || undefined));
    } catch (error) {
      setResponse({ status: 0, statusText: "Client error", durationMs: 0, headers: {},
        body: error instanceof Error ? error.message : "请求失败" });
    } finally {
      setRunning(false);
    }
  }

  return (
    <div className="page api-docs-page">
      <section className="page-heading page-heading--compact">
        <div><p className="eyebrow">LIVE CONTRACT</p><h2>API 文档</h2><p>基于当前 Service 契约查看接口，并在本地身份下动态调试。</p></div>
        <a className="wp-button wp-button--secondary" href={`${client.baseUrl}/openapi.yaml`} target="_blank" rel="noreferrer">OpenAPI YAML ↗</a>
      </section>
      <div className="api-layout">
        <aside className="panel endpoint-list">
          <div className="endpoint-search"><Icon name="search" /><input aria-label="筛选接口" placeholder="筛选接口…" /></div>
          <div className="endpoint-group"><h3>Service API <Badge tone="success">{openApi ? "live" : "offline"}</Badge></h3>
            {apiEndpoints.map((endpoint) => (
              <button type="button" key={`${endpoint.method}:${endpoint.path}`} className={endpoint.path === selected.path && endpoint.method === selected.method ? "endpoint-item endpoint-item--active" : "endpoint-item"} onClick={() => { setSelected(endpoint); setRequestPath(endpoint.path); setRequestBody(endpoint.exampleBody ?? ""); setResponse(undefined); }}>
                <span className="http-method">{endpoint.method}</span><span><strong>{endpoint.title}</strong><small>{endpoint.path}</small></span>
              </button>
            ))}
          </div>
        </aside>
        <section className="panel api-console">
          <div className="api-console-heading"><Badge tone="info">{selected.method}</Badge><input className="api-path-input" value={requestPath} onChange={(event) => setRequestPath(event.target.value)} aria-label="请求路径" /><Button variant="primary" onClick={() => void execute()} disabled={running}>{running ? "发送中…" : "发送请求"}</Button></div>
          <p className="api-description">{selected.description}</p>
          <div className="request-preview"><span>Request URL</span><code>{client.baseUrl || window.location.origin}{requestPath}</code></div>
          {selected.method !== "GET" && selected.method !== "DELETE" ? <label className="simple-field"><span>JSON Request Body</span><textarea rows={10} value={requestBody} onChange={(event) => setRequestBody(event.target.value)} spellCheck={false} /></label> : null}
          <div className="response-heading"><h3>Response</h3>{response ? <span><Badge tone={response.status < 400 ? "success" : "danger"}>{response.status} {response.statusText}</Badge> {response.durationMs} ms</span> : null}</div>
          {response ? <pre className="response-body"><code>{prettyBody(response.body)}</code></pre> : <div className="response-placeholder"><Icon name="code" /><p>发送请求后，结构化响应会显示在这里。</p></div>}
          <div className="api-safety-note"><span>i</span><p><strong>动态调试安全规则</strong><br />Secret 示例只显示占位符；所有写操作发送前二次确认，权限和审计仍由 Service 强制执行；API Client 拒绝跨源 URL，避免 Bearer Token 外发。</p></div>
        </section>
      </div>
    </div>
  );
}
