import { ApiError, type ApiTokenSummary, type Workspace, type WePushClient } from "@wepush-next/api-client";

export type WorkspaceRole = "VIEWER" | "OPERATOR" | "ADMIN";
export interface AdminWorkspace extends Workspace { role: WorkspaceRole; }
export interface AdminSession {
  securityEnabled: boolean;
  systemAdministrator: boolean;
  principalId: string;
  tokenId: string | null;
  workspaces: AdminWorkspace[];
  /** Older Service versions do not expose scoped session metadata or rename. */
  legacy?: boolean;
}
export interface AdminToken extends ApiTokenSummary { role?: WorkspaceRole; }

async function request<T>(client: WePushClient, path: string, method: "GET" | "POST" | "PATCH" = "GET",
  body?: unknown, signal?: AbortSignal): Promise<T> {
  // Reuse the configured Service client's origin validation and Authorization header.
  const response = await client.debugRequest(path, method, body === undefined ? undefined : JSON.stringify(body), signal);
  if (response.status < 200 || response.status >= 300) throw new ApiError(response.status, response.body);
  return JSON.parse(response.body) as T;
}

export async function sessionInfo(client: WePushClient, signal?: AbortSignal): Promise<AdminSession> {
  const value = await request<AdminSession>(client, "/api/v1/session", "GET", undefined, signal);
  if (!value || typeof value.securityEnabled !== "boolean" || typeof value.systemAdministrator !== "boolean"
      || typeof value.principalId !== "string" || (value.tokenId !== null && typeof value.tokenId !== "string")
      || !Array.isArray(value.workspaces)
      || value.workspaces.some((workspace) => typeof workspace.id !== "string"
        || !["VIEWER", "OPERATOR", "ADMIN"].includes(workspace.role))) {
    throw new Error("Service 会话信息格式不兼容，请确认后端版本。");
  }
  return value;
}

export function createWorkspace(client: WePushClient, name: string, signal?: AbortSignal): Promise<Workspace> {
  return request<Workspace>(client, "/api/v1/workspaces", "POST", { name }, signal);
}

export function renameWorkspace(client: WePushClient, workspaceId: string, name: string, version: number,
  signal?: AbortSignal): Promise<Workspace> {
  if (!/^[A-Za-z0-9._-]+$/.test(workspaceId)) throw new Error("Workspace ID 无效。");
  return request<Workspace>(client, `/api/v1/workspaces/${workspaceId}`, "PATCH", { name, version }, signal);
}

export async function detailedTokens(client: WePushClient, workspaceId: string, signal?: AbortSignal): Promise<AdminToken[]> {
  if (!/^[A-Za-z0-9._-]+$/.test(workspaceId)) throw new Error("Workspace ID 无效。");
  let tokens: AdminToken[];
  try {
    tokens = await request<AdminToken[]>(client, `/api/v1/workspaces/${workspaceId}/api-tokens/detailed`, "GET", undefined, signal);
  } catch (failure) {
    // Older Service versions still support legacy list/revoke; they simply omit role metadata.
    if (failure instanceof ApiError && failure.status === 404) tokens = await client.apiTokens(workspaceId, signal);
    else throw failure;
  }
  if (!Array.isArray(tokens) || tokens.some((token) => !token || typeof token.tokenId !== "string" || typeof token.name !== "string")) {
    throw new Error("Service token list response is incompatible");
  }
  return tokens;
}

export function canManageWorkspace(session: AdminSession | undefined, workspaceId: string): boolean {
  return Boolean(session && (session.systemAdministrator || session.workspaces.some(
    (workspace) => workspace.id === workspaceId && workspace.role === "ADMIN")));
}
