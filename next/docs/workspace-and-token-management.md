# Workspace 与 API Token 管理

从设置页进入 **Workspace 管理** 和 **API Tokens**。WebUI 与 Desktop 共用相同管理流程。

## 权限边界

| 操作 | 系统管理员 | Workspace ADMIN | OPERATOR / VIEWER |
| --- | --- | --- | --- |
| 查看、切换自己的 Workspace | 可查看全部 | 自己获授权的 Workspace | 自己获授权的 Workspace |
| 创建 Workspace | 支持 | 不支持 | 不支持 |
| 重命名 Workspace、配置资源策略 | 支持 | 当前获授权 Workspace | 不支持 |
| 查看、签发、撤销 API Token | 支持 | 当前获授权 Workspace | 不支持 |
| 查看全局 Agents | 支持 | 不支持 | 不支持 |

默认独立模式的本机回环 Service 可不启用 API 认证，此时为受信任本地管理身份。启用安全模式后，角色和范围由后端校验，前端隐藏操作并不能替代授权。远程网络访问不得关闭认证。

Workspace 重命名保留 ID、状态和历史资源，使用当前版本作乐观锁；并发编辑返回 HTTP 409，须刷新后重试。不提供直接删除、暂停或合并 Workspace，以免影响历史数据或活动任务。

## API Token

- 选择名称、角色（VIEWER、OPERATOR、ADMIN）及有效期（1～365 天）后签发。ADMIN 只作用于目标 Workspace，不会产生系统管理员权限。
- 明文仅在签发时返回，列表不包含明文或哈希。复制到受保护的凭据存储后关闭明文；不得发到日志、截图、公开群或代码仓库。
- 撤销需要确认，立即使相应令牌失效。撤销正在使用的令牌后须使用其他有效令牌重新连接。系统 Bootstrap Token 不在 Workspace 列表中，不能通过 Workspace 撤销入口撤销。

## REST API 及 SDK

所有路径共享既有 Bearer 认证；服务端按身份与 Workspace 范围校验请求。

| HTTP 接口 | 用途 |
| --- | --- |
| `GET /api/v1/session` | 当前身份、是否启用安全模式、当前令牌 ID 及有权访问的 Workspace 和角色；不返回令牌明文。 |
| `GET /api/v1/workspaces` / `POST /api/v1/workspaces` | 系统管理员列出或创建 Workspace，创建请求体为 `{"name":"项目 A"}`。 |
| `GET /api/v1/workspaces/{workspaceId}` | 查询有权访问的 Workspace。 |
| `PATCH /api/v1/workspaces/{workspaceId}` | 重命名，提交 `{"name":"项目 B","version":0}`（版本取自当前资源）。 |
| `GET /api/v1/workspaces/{workspaceId}/api-tokens` | 原有列表响应格式保持不变。 |
| `GET /api/v1/workspaces/{workspaceId}/api-tokens/detailed` | 新增角色感知列表，只返回安全元数据。 |
| `POST /api/v1/workspaces/{workspaceId}/api-tokens` | 签发，提交名称、角色和 ISO-8601 有效期，例如 `{"name":"只读查询","role":"VIEWER","ttl":"P7D"}`。 |
| `DELETE /api/v1/workspaces/{workspaceId}/api-tokens/{tokenId}` | 撤销指定范围内的 Token。 |

Remote Java SDK 对应方法：

```java
var session = client.security().session();
var accessible = session.workspaces();
var workspace = client.workspaces().get(workspaceId);
var renamed = client.workspaces().rename(workspace.id(), "项目 B", workspace.version());
var tokenMetadata = client.security().tokensDetailed(workspaceId);
```

旧版 SDK 的 `SecurityClient.TokenSummary`、构造器及原始 `tokens(...)` 响应结构不变。连接旧版 Service 时，1.4 UI 可使用原有全局管理员列表和 Token 管理能力；旧 Service 未提供角色感知详情、scoped 会话引导或 Workspace 重命名，请升级后端后使用完整功能。

认证、并发冲突和服务端校验由 REST 接口作为最终依据。
