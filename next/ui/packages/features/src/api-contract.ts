export type ApiMethod = "GET" | "POST" | "PUT" | "PATCH" | "DELETE";
export interface ApiEndpoint {
  method: ApiMethod;
  path: string;
  title: string;
  description: string;
  group?: string;
  exampleBody?: string;
}

const methods = new Set(["get", "post", "put", "patch", "delete"]);
const maxContractLength = 2_000_000;
const pathPattern = /^(?:\/api\/v1|\/internal\/agent\/v1)(?:\/(?:[A-Za-z0-9._-]+|\{[A-Za-z][A-Za-z0-9]*\}))+$/;
function isContractPath(path: string): boolean {
  return path === "/actuator/health" || (path.length <= 240 && pathPattern.test(path) && !path.split("/").some((part) => part === "." || part === ".."));
}
function label(value: string): string { return value.trim().replace(/^['"]|['"]$/g, "").slice(0, 300); }
function operationTitle(value: string): string { return label(value).replace(/([a-z0-9])([A-Z])/g, "$1 $2"); }
export function apiGroup(path: string): string {
  if (path.startsWith("/internal/")) return "Agent Internal";
  const [, , , area, , resource] = path.split("/");
  const group = area === "workspaces" && resource ? resource : area ?? "system";
  return group.charAt(0).toUpperCase() + group.slice(1);
}

/** Read only the top-level paths and operation headings in the Service's canonical
 * OpenAPI YAML. No reference expansion, tags evaluation, anchors, or arbitrary YAML
 * object construction. Unsupported documents fail closed to the built-in catalog. */
export function parseApiContract(text: string): ApiEndpoint[] {
  if (!text || text.length > maxContractLength) return [];
  const result: ApiEndpoint[] = [];
  let inPaths = false, path = "", current: ApiEndpoint | undefined;
  const seen = new Set<string>();
  for (const line of text.split(/\r?\n/)) {
    if (/^paths:\s*(?:#.*)?$/.test(line)) { inPaths = true; continue; }
    if (!inPaths) continue;
    if (/^[^\s#]/.test(line)) break;
    const pathMatch = /^ {2}(\/[A-Za-z0-9._/{}-]+):\s*(?:#.*)?$/.exec(line);
    if (pathMatch) { path = isContractPath(pathMatch[1]!) ? pathMatch[1]! : ""; current = undefined; continue; }
    if (/^ {2}\S/.test(line)) { path = ""; current = undefined; continue; }
    const methodMatch = /^ {4}([a-z]+):\s*(?:#.*)?$/.exec(line);
    if (methodMatch) {
      current = undefined;
      if (!path || !methods.has(methodMatch[1]!)) continue;
      const method = methodMatch[1]!.toUpperCase() as ApiMethod;
      const key = `${method}:${path}`;
      if (seen.has(key)) continue;
      seen.add(key);
      current = { method, path, title: `${method} ${path.split("/").at(-1)}`, description: "Service 契约中的接口。", group: apiGroup(path) };
      result.push(current);
      if (result.length >= 500) break;
      continue;
    }
    if (/^ {4}\S/.test(line)) { current = undefined; continue; }
    if (!current) continue;
    const property = /^ {6}(operationId|summary|description|tags):\s*(.*)$/.exec(line);
    if (!property) continue;
    const [, name, value] = property;
    if (!value || /^[>|]/.test(value)) continue;
    if (name === "operationId") current.title = operationTitle(value);
    else if (name === "summary") current.title = label(value);
    else if (name === "description") current.description = label(value);
    else {
      const group = /^\[\s*([A-Za-z][A-Za-z0-9 _-]{0,50})\s*(?:,|\])/.exec(value)?.[1]?.trim();
      if (group) current.group = group;
    }
  }
  return result;
}

const workspacePrefix = "/api/v1/workspaces/{workspaceId}";
const allowedReads = new Set([
  "/actuator/health", "/api/v1/system/info", "/api/v1/providers", "/api/v1/agents", "/api/v1/session", "/api/v1/workspaces",
  "/api/v1/agents/{agentId}", "/api/v1/providers/{providerId}/versions/{version}/schemas/{schemaKind}",
  ...["", "/accounts", "/accounts/{accountId}", "/accounts/{accountId}/authentication-circuit", "/messages", "/messages/{messageId}",
    "/messages/{messageId}/revisions", "/audiences", "/audiences/{audienceId}", "/jobs", "/jobs/{jobId}", "/schedules", "/schedules/{scheduleId}",
    "/runs", "/runs/{runId}", "/runs/{runId}/items", "/overview"].map((path) => workspacePrefix + path),
]);
export function mayDebug(endpoint: ApiEndpoint): boolean { return endpoint.method === "GET" && allowedReads.has(endpoint.path); }
export function workspacePath(path: string, workspaceId: string): string {
  return path.replace("{workspaceId}", workspaceId);
}
export function validDebugPath(endpoint: ApiEndpoint, workspaceId: string, candidate: string): boolean {
  if (!mayDebug(endpoint) || !/^[A-Za-z0-9._-]+$/.test(workspaceId) || workspaceId === "." || workspaceId === ".." || candidate.length > 2048 || /[\s\\#]/.test(candidate)) return false;
  const [path, query] = candidate.split("?", 2);
  if (!path || !path.startsWith("/") || path.includes("%") || path.includes("//")) return false;
  const actual = path.split("/"), template = workspacePath(endpoint.path, workspaceId).split("/");
  if (actual.length !== template.length) return false;
  if (!template.every((part, i) => /^{[A-Za-z][A-Za-z0-9]*}$/.test(part) ? /^[A-Za-z0-9._-]+$/.test(actual[i]!) && actual[i] !== "." && actual[i] !== ".." : part === actual[i])) return false;
  if (query !== undefined) {
    if (candidate.indexOf("?") !== candidate.lastIndexOf("?")) return false;
    const params = new URLSearchParams(query);
    const permitted = new Set(["limit", "cursor", "name", "status", "from", "to", "offset", "state", "revision"]);
    for (const [key, value] of params) if (!permitted.has(key) || value.length > 512) return false;
  }
  return true;
}

function shellQuote(value: string): string { return "'" + value.replaceAll("'", "'\\''") + "'"; }
export function redactedCurl(endpoint: ApiEndpoint, workspaceId: string, baseUrl: string): string {
  let origin = "https://SERVICE_HOST";
  try {
    const parsed = new URL(baseUrl || window.location.origin);
    if (["https:", "http:"].includes(parsed.protocol) && !parsed.username && !parsed.password) origin = parsed.origin;
  } catch { /* keep safe placeholder */ }
  const path = workspacePath(endpoint.path, /^[A-Za-z0-9._-]+$/.test(workspaceId) ? workspaceId : "WORKSPACE_ID");
  // Generate only from trusted template and static placeholder. Never copy entered
  // IDs, query strings, response bodies, selected Token, or request bodies.
  const command = `curl --globoff --request ${endpoint.method} ${shellQuote(origin + path)} \\\n  --header 'Authorization: Bearer YOUR_API_TOKEN' \\\n  --header 'Accept: application/json'`;
  return ["POST", "PUT", "PATCH"].includes(endpoint.method) ? command + " \\\n  --header 'Content-Type: application/json' \\\n  --data '{\"replace_with\":\"REDACTED_BODY\"}'" : command;
}
