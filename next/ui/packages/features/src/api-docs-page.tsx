import { useEffect, useState } from "react";
import { type DebugResponse, WePushClient } from "@wepush-next/api-client";
import { Badge, Button } from "@wepush-next/ui";
import { downloadBlob, prettyBody, Icon } from "./feature-shared";

import { apiGroup, mayDebug, parseApiContract, redactedCurl, validDebugPath, workspacePath, type ApiEndpoint } from "./api-contract";
import "./p2-resource.css";
export type { ApiEndpoint } from "./api-contract";

export const apiEndpoints: ApiEndpoint[] = [
  { method: "GET", path: "/actuator/health", title: "Health", description: "检查 Service 是否可用" },
  { method: "GET", path: "/api/v1/system/info", title: "System info", description: "读取产品版本、模式与服务器时间" },
  { method: "GET", path: "/api/v1/providers", title: "List providers", description: "返回当前进程发现的 Provider 清单" },
  { method: "GET", path: "/api/v1/agents", title: "List agents", description: "读取 Agent 会话、容量、心跳和 Provider 能力" },
  { method: "GET", path: "/api/v1/workspaces/{workspaceId}/accounts", title: "List accounts", description: "读取当前工作区的 Provider 账号" },
  { method: "GET", path: "/api/v1/workspaces/{workspaceId}/messages", title: "List messages", description: "读取消息模板及当前不可变修订" },
  { method: "GET", path: "/api/v1/workspaces/{workspaceId}/audiences", title: "List audiences", description: "读取受众及当前快照元数据" },
  { method: "GET", path: "/api/v1/workspaces/{workspaceId}/jobs", title: "List jobs", description: "读取任务组合与执行策略" },
  { method: "GET", path: "/api/v1/workspaces/{workspaceId}/runs", title: "List runs", description: "读取执行状态和结果计数" },
  { method: "GET", path: "/api/v1/workspaces/{workspaceId}/schedules", title: "List schedules", description: "读取 Cron 调度定义" },
  { method: "POST", path: "/api/v1/workspaces/{workspaceId}/schedules", title: "Create schedule", description: "为任务创建数据库幂等调度", exampleBody: '{\n  "name": "Daily",\n  "jobId": "job_id",\n  "cronExpression": "0 0 9 * * *",\n  "timezone": "Asia/Shanghai",\n  "misfirePolicy": "FIRE_ONCE",\n  "enabled": true\n}' },
  { method: "GET", path: "/api/v1/workspaces/{workspaceId}/audit-events", title: "Audit events", description: "读取工作区审计日志" },
  { method: "POST", path: "/api/v1/workspaces/{workspaceId}/agent-enrollment-tokens", title: "Create enrollment token", description: "为当前 Workspace 签发一次性 Agent 注册令牌", exampleBody: '{\n  "name": "new-agent",\n  "ttl": "PT15M"\n}' },
];

export function ApiDocsPage({ client, workspaceId = "ws_default", canWrite = true }: { client: WePushClient; workspaceId?: string; canWrite?: boolean }) {
  const [selectedKey, setSelectedKey] = useState("GET:/api/v1/system/info");
  const [response, setResponse] = useState<DebugResponse>();
  const [running, setRunning] = useState(false);
  const [contract, setContract] = useState<ApiEndpoint[]>([]);
  const [query, setQuery] = useState("");
  const [method, setMethod] = useState("全部");
  const [copied, setCopied] = useState("");
  const [requestPath, setRequestPath] = useState("/api/v1/system/info");
  const [request, setRequest] = useState<AbortController>();
  const endpoints = contract.length ? contract : apiEndpoints;
  const selected = endpoints.find((item) => `${item.method}:${item.path}` === selectedKey) ?? endpoints[0]!;
  const canDebug = mayDebug(selected);
  const valid = validDebugPath(selected, workspaceId, requestPath);
  const curl = redactedCurl(selected, workspaceId, client.baseUrl);
  const visible = endpoints.filter((item) => (method === "全部" || item.method === method) &&
    `${item.method} ${item.title} ${item.description} ${item.group ?? apiGroup(item.path)} ${workspacePath(item.path, workspaceId)}`.toLowerCase().includes(query.trim().toLowerCase()));
  const groups = [...new Set(visible.map((item) => item.group ?? apiGroup(item.path)))];

  useEffect(() => {
    const controller = new AbortController();
    setContract([]);
    void client.openApi(controller.signal).then((text) => { if (!controller.signal.aborted) setContract(parseApiContract(text)); }).catch(() => undefined);
    return () => controller.abort();
  }, [client]);
  useEffect(() => {
    setRequestPath(workspacePath(selected.path, workspaceId)); setResponse(undefined); setCopied("");
    setRunning(false); request?.abort(); setRequest(undefined);
  }, [selected.path, selected.method, workspaceId, client]);
  useEffect(() => () => request?.abort(), [request]);

  async function execute() {
    if (!canDebug || !valid || running) return;
    const controller = new AbortController(); setRequest(controller); setRunning(true); setResponse(undefined);
    try {
      const result = await client.debugRequest(requestPath, "GET", undefined, controller.signal);
      if (!controller.signal.aborted) setResponse(result);
    } catch (error) {
      if (!controller.signal.aborted) setResponse({ status: 0, statusText: "Client error", durationMs: 0, headers: {},
        body: error instanceof Error ? error.message : "请求失败" });
    } finally { if (!controller.signal.aborted) setRunning(false); }
  }
  async function downloadContract() {
    try {
      const yaml = await client.openApi(AbortSignal.timeout(8_000));
      downloadBlob(new Blob([yaml], { type: "application/yaml" }), "openapi.yaml");
      setCopied("已准备 OpenAPI YAML 文件。");
    } catch (error) {
      setCopied(error instanceof Error ? error.message : "OpenAPI 下载失败");
    }
  }
  async function copy() {
    try { await navigator.clipboard.writeText(curl); setCopied("已复制脱敏 cURL 示例"); }
    catch { setCopied("无法访问剪贴板，请手动复制下方示例。"); }
  }

  return (
    <div className="page api-docs-page">
      <section className="page-heading page-heading--compact">
        <div><p className="eyebrow">LIVE CONTRACT · {workspaceId}</p><h2>API 文档</h2><p>按当前 Service 的契约查阅接口；只读调试使用当前 Workspace 和身份。</p></div>
        {window.wepushDesktop?.connection ? <Button onClick={() => void downloadContract()}>下载 OpenAPI YAML</Button> :
          <a className="wp-button wp-button--secondary" href={`${client.baseUrl}/openapi.yaml`} target="_blank" rel="noreferrer">OpenAPI YAML ↗</a>}
      </section>
      <div className="api-layout">
        <aside className="panel endpoint-list">
          <div className="endpoint-search"><Icon name="search" /><input aria-label="筛选接口" placeholder="名称、路径、分组…" value={query} onChange={(event) => setQuery(event.target.value)} /></div>
          <label className="api-method-filter"><span>请求方法</span><select value={method} onChange={(event) => setMethod(event.target.value)} aria-label="请求方法">{["全部", "GET", "POST", "PUT", "PATCH", "DELETE"].map((item) => <option key={item}>{item}</option>)}</select></label>
          <p className="api-catalog-status"><Badge tone={contract.length ? "success" : "warning"}>{contract.length ? "Service 实时契约" : "离线基础契约"}</Badge> {visible.length} / {endpoints.length} 个接口</p>
          <div className="api-catalog-results">{groups.map((group) => <div className="endpoint-group" key={group}><h3>{group}</h3>
            {visible.filter((item) => (item.group ?? apiGroup(item.path)) === group).map((endpoint) => (
              <button type="button" key={`${endpoint.method}:${endpoint.path}`} aria-current={endpoint === selected ? "true" : undefined} className={endpoint === selected ? "endpoint-item endpoint-item--active" : "endpoint-item"} onClick={() => setSelectedKey(`${endpoint.method}:${endpoint.path}`)}>
                <span className="http-method">{endpoint.method}</span><span><strong>{endpoint.title}</strong><small title={workspacePath(endpoint.path, workspaceId)}>{workspacePath(endpoint.path, workspaceId)}</small></span>
              </button>
            ))}
          </div>)}{!visible.length ? <div className="api-catalog-empty">没有匹配的接口。<Button variant="ghost" onClick={() => { setQuery(""); setMethod("全部"); }}>清除筛选</Button></div> : null}</div>
        </aside>
        <section className="panel api-console">
          <div className="api-console-heading"><Badge tone="info">{selected.method}</Badge><input className="api-path-input" value={requestPath} disabled={!canDebug || running} onChange={(event) => { setRequestPath(event.target.value); setResponse(undefined); }} aria-label="请求路径" /><Button variant="primary" onClick={() => void execute()} disabled={!canDebug || !valid || running}>{running ? "发送中…" : "发送请求"}</Button></div>
          <p className="api-description">{selected.description}</p>
          {!canDebug ? <p className="api-access-note">{selected.method !== "GET" && !canWrite ? "当前角色只读，不能执行写入请求。" : "此接口仅供文档查阅。若需执行写入、发送、凭据或内部操作，请使用对应的安全工作流。"}</p> : !valid ? <p className="api-access-note" role="status">请填写路径占位符；请求必须匹配当前接口和 Workspace，不允许跨路径或跨工作区。</p> : null}
          <div className="request-preview"><span>Request URL</span><code>{client.baseUrl || window.location.origin}{requestPath}</code></div>
          <div className="response-heading"><h3>cURL 示例（脱敏）</h3><Button variant="ghost" onClick={() => void copy()}>复制 cURL</Button></div>
          <pre className="api-curl-example"><code>{curl}</code></pre>{copied ? <p role="status" className="api-description">{copied}</p> : null}
          <div className="response-heading"><h3>Response</h3>{response ? <span><Badge tone={response.status >= 200 && response.status < 400 ? "success" : "danger"}>{response.status} {response.statusText}</Badge> {response.durationMs} ms</span> : null}</div>
          {response ? <pre className="response-body"><code>{prettyBody(response.body)}</code></pre> : <div className="response-placeholder"><Icon name="code" /><p>{canDebug ? "发送请求后，结构化响应会显示在这里。" : "文档模式，不发送请求。"}</p></div>}
          <div className="api-safety-note"><span>i</span><p><strong>动态调试安全规则</strong><br />仅允许受支持的只读接口；Service 强制验证权限。示例不复制 Token、请求体、实际参数或响应数据。</p></div>
        </section>
      </div>
    </div>
  );
}
