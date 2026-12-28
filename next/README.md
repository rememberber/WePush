# WePush Next

[![Next 1.8.0](https://img.shields.io/badge/Next-1.8.0-green.svg)](https://github.com/rememberber/WePush/releases/tag/next-v1.8.0)
[![MIT License](https://img.shields.io/github/license/rememberber/WePush.svg)](../LICENSE.txt)

> 当前版本：`1.8.0`（稳定发行）。WePush Next 是可下载、可安装、由用户自行部署和运维的消息推送产品，与 Classic 完全独立；它不会覆盖 Classic 的安装或数据。

轻量 Tauri Desktop 与 WebUI 共用 React 前端，Java 25 Service/Agent 负责消息任务、调度、运行控制与数据治理。个人可以本机便携运行，团队可以独立自建或集成 API/SDK。项目不建设承载用户数据的官方公共 SaaS、注册计费订阅或云 KMS；使用自己的渠道账户和额度。

![Next 1.8.0 总览：合成运行趋势、连接状态和近期工作](docs/screenshots/1.8.0/overview-dark.png)

[三分钟上手](docs/quickstart-3min.md) · [完整用户指南](docs/user-guide.md) · [渠道配置指南](docs/provider-guide.md) · [Classic/Next 兼容矩阵](docs/classic-next-channel-matrix.md) · [1.8.0 发行说明](docs/releases/1.8.0.md)

## 下载与安装

| 本机系统 | Full（内置 Java 25 和便携后端） | Lite（纯客户端，使用独立 Service） |
| --- | --- | --- |
| macOS Apple Silicon | [DMG（推荐）](https://github.com/rememberber/WePush/releases/download/next-v1.8.0/wepush-next-desktop-tauri-1.8.0-macos-arm64.dmg) · [ZIP](https://github.com/rememberber/WePush/releases/download/next-v1.8.0/wepush-next-desktop-tauri-1.8.0-macos-arm64.zip) | [DMG](https://github.com/rememberber/WePush/releases/download/next-v1.8.0/wepush-next-desktop-tauri-lite-1.8.0-macos-arm64.dmg) · [ZIP](https://github.com/rememberber/WePush/releases/download/next-v1.8.0/wepush-next-desktop-tauri-lite-1.8.0-macos-arm64.zip) |
| Windows x64 | [ZIP](https://github.com/rememberber/WePush/releases/download/next-v1.8.0/wepush-next-desktop-tauri-1.8.0-windows-x64.zip) | [ZIP](https://github.com/rememberber/WePush/releases/download/next-v1.8.0/wepush-next-desktop-tauri-lite-1.8.0-windows-x64.zip) |
| Linux x64 | [TAR.GZ](https://github.com/rememberber/WePush/releases/download/next-v1.8.0/wepush-next-desktop-tauri-1.8.0-linux-x64.tar.gz) | [TAR.GZ](https://github.com/rememberber/WePush/releases/download/next-v1.8.0/wepush-next-desktop-tauri-lite-1.8.0-linux-x64.tar.gz) |

macOS 双击已核验 DMG，将 WePush Next.app 拖入 Applications；Windows/Linux 解压完整目录后运行。Windows 需要 WebView2 Runtime，Linux 需要 WebKitGTK 4.1 与 GTK 3。macOS Intel 和 Linux ARM64 目前没有正式原生 Desktop 包；可连接自建 WebUI，或选用兼容 Java 25 的独立后端。Full 不另装 Java，普通桌面推送不需要 Node.js；仅 AI 助手接入需要 Node.js 24+。

所有发行物统一位于 [next-v1.8.0 正式 Release](https://github.com/rememberber/WePush/releases/tag/next-v1.8.0)。**先验证固定 Ed25519 公钥的签名元数据，再核对同一官方清单和目标文件 SHA-256**；商业 OS 代码签名与发行元数据签名是不同的机制，不应以任意随包公钥替代信任锚。[发行签名、验证命令与来源证明](docs/release-security.md) · [OS 未商业签名说明](UNSIGNED-NOTICE.md)。

### 独立 Service、OCI 和 SDK

| 用途 | 发行物或入口 |
| --- | --- |
| Standalone 完整包（含 Java 25） | [Linux x64](https://github.com/rememberber/WePush/releases/download/next-v1.8.0/wepush-next-1.8.0-linux-x64.tar.gz) · [macOS arm64](https://github.com/rememberber/WePush/releases/download/next-v1.8.0/wepush-next-1.8.0-macos-arm64.zip) · [Windows x64](https://github.com/rememberber/WePush/releases/download/next-v1.8.0/wepush-next-1.8.0-windows-x64.zip) |
| 已有 Java 25+ 或分组件部署 | [精简 TAR.GZ](https://github.com/rememberber/WePush/releases/download/next-v1.8.0/wepush-next-1.8.0.tar.gz) · [精简 ZIP](https://github.com/rememberber/WePush/releases/download/next-v1.8.0/wepush-next-1.8.0.zip) |
| Docker / Kubernetes（Linux amd64/arm64） | `ghcr.io/rememberber/wepush-next-service:1.8.0` · `ghcr.io/rememberber/wepush-next-agent:1.8.0` · [部署指南](docs/deployment-and-operations.md) |
| Java 集成 | [Remote/Embedded Java SDK](https://github.com/rememberber/WePush/releases/download/next-v1.8.0/wepush-next-java-sdk-1.8.0.zip) |
| 运营商协议短信 Agent 扩展 | 同版 Release 的 `wepush-provider-{cmpp,smgp,sgip,smpp}-1.8.0.zip`、`wepush-provider-trusted-key-1.8.0.env` 及旁路 SHA-256；依照[部署指南](docs/deployment-and-operations.md)验签安装 |

独立 Service 适合需要退出 Desktop 后仍持续执行的场景。便携后端随桌面正常退出而安全停止，不会停止外部或远程 Service。该项目只提供自建软件，不代管用户业务。

## 三分钟安全体验

1. Full 开启「本机 WePush Next Service → 启动便携式后端」；Lite 连接本机或可信远程 HTTPS Service。等待 **Service 已连接**。
2. 总览展开「三分钟安全演练」，选系统告警或订单通知，预览合成模板及两条受众，点击「创建示例并仅演练」。本工作区需 Operator/Admin 权限。
3. 在运行中心核对 Dry Run 成功 2/2。示例地址为保留的 `example.invalid`，不需要真实渠道账号，不建立调度，不外发消息。正式发送须使用独立真实资源并明确确认。

![三分钟安全演练的示例模板及合成数据（未执行任何写入）](docs/screenshots/1.8.0/practice-dark.png)

<details>
<summary>向导与运行中心截图</summary>

![Next 六步推送向导](docs/screenshots/1.8.0/wizard-dark.png)
![Next Dry Run 明细与状态筛选](docs/screenshots/1.8.0/run-results-dark.png)

</details>

截图源自精确 1.8.0 发布版本的 WebUI，采用模拟 Service API，不访问任何真实渠道；桌面共用同一前端。[截图来源与复现](../docs/readme-screenshots.md)。

经典客户端的数据不会自动迁移。若已有 Classic 本机资源，请先备份并通过[Classic 迁移助手](docs/classic-migration.md)预览，同名及不兼容项明确跳过，默认停用迁入账号和任务。

## 当前能力与架构

- **配置与业务：**14 个内置 Provider（HTTP、SMTP、飞书/钉钉/企微机器人、阿里云/金山云/腾讯云/华为云短信、微信公众号、小程序、企业微信应用、极光推送/短信）；CMPP/SMGP/SGIP/SMPP 独立签名插件。渠道参数与兼容边界以当前 Schema 和[Provider 指南](docs/provider-guide.md)为准。
- **六步向导与治理：**账号、消息、变量及受众预览，文件或粘贴导入，会话内草稿；Workspace 与 Token 角色、分页、内容修订和审计；调度默认停用，核对时区与下次执行后启用。
- **运行可靠性：**终态 SSE 停止重连、断流有界退避及 Last-Event-ID 回放；已加载分页保留。明确失败或未发送的正式任务项经确认才重试，UNKNOWN 只核验；兼容旧服务时从 Job 重新发起 Dry Run，避免误触正式投递。受理不等于送达，阿里云国内短信提供受限只读回执核对。
- **桌面安全多连接：**Full/Lite 按本机或独立远程 HTTPS 源保存凭证，切换身份隔离会话；连接远程 Service 不会授予本机生命周期操作。可搜索 OpenAPI 实际契约与只读调试。
- **可自建及扩展：**纯 Java Core/API 与 Provider SPI；SQLite/PostgreSQL/Flyway、Agent Lease/Fencing、安全 Secret Envelope、脱敏诊断、持久 Artifact、远端执行及 API/SDK 集成。详见[稳定性手册](docs/stability-runbook.md)。

| 组件 | 主要职责 |
| --- | --- |
| [Core / Engine](core/) · [Provider SPI](providers/) | 纯 Java 执行内核、并发/重试/运行状态与消息渠道扩展；Core 不直接暴露网络 API |
| [Service](service/) | 配置、调度、执行 API、Secret、Artifact、审计、WebUI 与 Agent 控制面，可内嵌 Engine |
| [Agent](agent/) | 远程 Lease、相同 Core Engine 执行、事件与结果回传 |
| [Remote Java SDK](sdk/sdk-java/) · [Embedded Java SDK](sdk/embedded-java/) | 通过公开 Service API 集成，或在业务 JVM 中直接运行 Engine |
| [WebUI](ui/apps/web/) · [共享前端](ui/) | React/Vite/TypeScript 界面、Schema 渲染和 API 客户端 |
| [Tauri Desktop](ui/apps/desktop-tauri/) | 默认桌面外壳，Rust + 系统 WebView、安全 Keyring、Full/Lite 独立签名更新；[Electron 源码](ui/apps/desktop/)仅保留历史回退/回归 |

常用调用方式：WebUI / Desktop / Remote SDK → Service → 内嵌 Core，或 Service → Agent → Core → Provider；Embedded SDK 直接在业务进程内运行，无需 Service。

[产品目标与边界](docs/product-scope-and-roadmap.md) · [架构概要](docs/architecture-and-high-level-design.md) · [详细设计](docs/detailed-design.md) · [ADR](docs/adr/) · [实现状态](docs/implementation-status.md)

## 版本更新、安全与兼容性

- 当前 1.8.0 延续 V18 数据库和 Java 25 基线。Tauri Full/Lite 默认开启自动检查和静默签名下载，已有关闭选择保持生效；安装仍须明确确认，同版型签名 ZIP 更新，不自动停机或升级远程 Service。
- 老 Electron 与 Tauri 安装目录和凭据独立，首次跨壳升级必须[手动迁移、离线备份验证及重新认证](docs/tauri-migration.md)，不能由 Electron 更新器直接切换到 Tauri。
- 更新助手安全替换、就绪确认及失败回滚，并静默清理已明确完成及到期的更新残留，不擅自清理业务数据与备份。独立 Web/Service 仅可选提示版本，服务器由管理员升级。
- 1.8.0 相同提交的 CI 构建晋升后发布；完整原生三平台门禁 16/16，正式发行 4/4，30 项附件及签名清单通过验证。本机 100,000 条持久化合成 Dry Run 零真实发送；真实厂商投递、物理休眠和 1h/24h 长稳仍需相应环境验证。

[版本发行与验收](docs/releases/1.8.0.md) · [1.x 兼容性策略](docs/compatibility-policy.md) · [升级回滚与备份](docs/upgrade-guide.md) · [发行安全](docs/release-security.md) · [变更记录](CHANGELOG.md) · [全部历史发行说明](docs/releases/)。1.6.0 为候选版本，P3 回执、迁移、可靠性和签名能力随 1.7.0 首次正式交付。自 1.7.0 默认 Tauri，自 1.7.1 清理更新残留，1.7.2 起 macOS 提供 DMG，1.7.3 起晋升同一 CI 产物，1.7.4 起默认自动检查与下载。

## AI 助手接入（MCP / Skill）

启动 Next Service 并配置渠道账号后，打开 **设置 → AI 助手接入**，核对 Service URL 与当前 Workspace：

- **Desktop：**点击 **一键接入 Codex** 安装 MCP + Skill，或选择 **仅安装 Skill**；Tauri Desktop 安装 AI 接入需要本机 Node.js 24+，普通推送不需要。其他支持 stdio MCP 的客户端可使用 **导出通用 MCP 配置**。
- **WebUI / 新构建发行包：**下载页面提供的独立安装器，或使用发行包中的 `ai/wepush-ai.mjs`，通过 Node.js 24+ 执行安装命令：

```bash
node ./wepush-ai.mjs install --target codex --url http://127.0.0.1:18990 --workspace ws_default
```

安装后重新连接 Codex MCP，必要时重启 Codex。MCP 名称为 `wepush`，Skill 位于 `~/.agents/skills/wepush`，可与 Classic 的 `wepush-classic` 同时安装。启用 Service 认证时，在 AI 客户端环境中设置 `WEPUSH_API_TOKEN`；安装器不复制登录 Token。

助手可以发现 Provider Schema、查询现有资源、创建消息/受众/任务、执行 Dry Run、准备与提交正式发送，以及查询结果、暂停、恢复或取消运行。正式发送需核对预览并取得覆盖内容与受众的用户授权；网络超时后保留原请求编号，先查询运行结果。

完整工具列表、权限要求、其他客户端配置及排错见[《AI 助手接入指南》](docs/ai-integration.md)。Classic 的入口与执行范围见[《Classic 接入指南》](../docs/classic-ai-integration.md)。

## 开发与本机验证（源码）

```bash
cd next
./mvnw verify
```

完整构建、三平台安装、Server/HA、Agent Enrollment、插件升级和恢复步骤见 [`docs/deployment-and-operations.md`](docs/deployment-and-operations.md)。安全问题请按 [`SECURITY.md`](SECURITY.md) 私下报告。

## Desktop 首次启动（便携式后端）

个人电脑建议使用 Desktop Full 发行包内的便携式后端：打开应用，在首页点击 **启动便携式后端**，等待连接成功，再配置 Provider、消息和受众。不需要管理员权限，也不会注册系统服务。

- Lite 不内置后端：连接已有本机 Service，或在「设置 → 连接与身份」添加可信远程 HTTPS 源。若选择独立解压的后端，请下载匹配系统和架构的完整后端包（包含 lib/wepush-next-service.jar 与 runtime/bin/java 或 java.exe），解压后点击 **选择已解压后端包**。精简包需要本机 Java 25+。
- 便携式后端只监听本机回环地址（127.0.0.1:18990），使用 Desktop 用户数据目录下独立的 portable-service 数据库、密钥和日志。不会读取系统 Service 的配置或数据库。请保留该目录，不要将它与系统 Service 的数据混用。
- 在设置的本机 Service 面板，同一便携式后端按钮可启动或安全停止后端，显示实时运行状态；系统服务的启停入口独立。Desktop 退出时会停止自己启动的后端；需要无人值守调度、退出 Desktop 后持续运行，请选用正式系统服务安装方式。如果已安装系统服务，Desktop 优先使用系统服务，不同时启动便携式实例。
- 仅本机配置提供本机 Service 的启停和维护；远程配置的请求通过 native Broker 按源隔离凭据，不会停止、升级或备份远程 Service。[连接与凭据指南](docs/desktop-connections.md)说明 HTTPS 证书与直连限制。
- 本机端口被其他程序占用时不会自动终止其他进程。若已手工启动 Service，使用 **重新连接**；若启动失败，查看 **最近日志** 与 **诊断**。

## 启动 Service

```bash
cd next
./mvnw -pl service/service-app -am package -DskipTests
java -jar service/service-app/target/wepush-next-service.jar
```

Service 默认只监听 `127.0.0.1:18990`。启动后可访问：

- `http://127.0.0.1:18990/actuator/health`
- `http://127.0.0.1:18990/api/v1/system/info`
- `http://127.0.0.1:18990/api/v1/providers`
- `http://127.0.0.1:18990/api/v1/agents`
- `http://127.0.0.1:18990/openapi.yaml`

本地无认证模式只允许监听回环地址；将 `WEPUSH_BIND_ADDRESS` 改为非回环地址时必须同时开启 `WEPUSH_SECURITY_ENABLED=true` 并配置足够强度的 `WEPUSH_BOOTSTRAP_TOKEN`，否则 Service 拒绝启动。

Standalone 数据默认保存到 `.local/data/wepush-next.db`，可通过 `WEPUSH_DATABASE_PATH` 指定其他位置。Service 首次启动会运行 Flyway 迁移并创建 `ws_default` 工作区。

Secret 默认使用本地信封加密：密文进入 SQLite，主密钥单独保存到 `.local/secrets/master-key.json`。可通过 `WEPUSH_MASTER_KEY_PATH` 修改路径，或使用 `WEPUSH_MASTER_KEY_BASE64` 注入 32-byte Base64 主密钥。已有密文但主密钥缺失、权限不安全或认证失败时，Service 会失败关闭，不会生成新密钥覆盖。

Artifact 默认保存到 `.local/artifacts`，SQLite 只保存元数据、SHA-256、大小和生命周期状态。可通过 `WEPUSH_ARTIFACT_ROOT` 修改根目录；临时结果导出默认保留 24 小时，可通过 `WEPUSH_EXPORT_RETENTION` 使用 ISO-8601 Duration 调整。Service 会按 `WEPUSH_RETENTION_INTERVAL` 周期回收过期且未 Pin/Legal Hold 的文件。

## 启动 WebUI 开发环境

```bash
cd next/ui
pnpm install
pnpm check
pnpm dev
```

WebUI 默认运行在 `http://127.0.0.1:5173`，开发代理连接本地 Service。界面、API Client、Schema Renderer、设计 Token 与 Tauri / Electron Desktop 外壳均在同一个 pnpm Workspace 内；默认开发入口为 Tauri，Electron 旧壳仅用于回退与回归。

## 启动 Agent

```bash
cd next
./mvnw -pl agent/agent-app -am package -DskipTests
java -jar agent/agent-app/target/wepush-next-agent.jar
```

Agent 默认主动连接 `127.0.0.1:19090` 的 gRPC 双向控制流，发送 Hello 和周期心跳，断线后使用带抖动的指数退避重连；Sequence 与 Lease Fence Journal 默认保存在 `.local/agent/agent-state.properties`。

常用环境变量：

- `WEPUSH_AGENT_ID`：稳定 Agent 身份，默认 `local-agent`。
- `WEPUSH_SERVICE_HOST` / `WEPUSH_AGENT_GRPC_PORT`：Service gRPC 地址，默认 `127.0.0.1:19090`。
- `WEPUSH_AGENT_GRPC_TOKEN`：仅用于回环开发/Bootstrap 的共享 Token；正式 Agent 使用 Enrollment Credential。
- `WEPUSH_AGENT_GRPC_PLAINTEXT`：本地开发默认 `true`；远端部署应关闭并使用 TLS。
- `WEPUSH_AGENT_STATE_PATH`：Agent Journal 文件位置。

Service 的 gRPC 端口默认只绑定回环地址。暴露到非回环地址时强制 TLS，HTTP Lease/Artifact 与 gRPC 都拒绝匿名 Agent；正式生产通过一次性 Enrollment 获取长期 Credential 和客户端证书，并使用 mTLS。共享 Token 只保留为回环开发兼容入口。

要把 Run 交给独立 Agent 执行，Service 使用以下配置启动：

```bash
WEPUSH_EXECUTION_MODE=remote \
WEPUSH_AGENT_PUBLIC_BASE_URL=http://127.0.0.1:18990 \
java -jar service/service-app/target/wepush-next-service.jar
```

远端模式会按 Provider ID/版本和可用容量选择在线 Agent，持久化带 Epoch/Fencing Token 的 Lease。Agent 校验冻结 Execution Spec 与 Audience 的 SHA-256 后 ACK，随后使用同一 Core Engine 执行，并经 gRPC 回传事件、Item Result、命令确认和 Run Summary。

需要 Secret 的远端 Run 会使用 Agent 在 Hello 中发布的会话级 X25519 公钥。Service 只解析冻结配置中实际引用的最小 Secret 集，使用一次性 X25519、HKDF-SHA-256 和 AES-256-GCM 加密，并绑定 Agent、Run、Lease、Epoch、Fencing Token 与过期时间。Agent 仅在内存中解密，运行结束立即清零，不写入 Journal。正式跨主机部署仍应关闭明文 gRPC 并配置 TLS；Secret Envelope 不替代 Agent 身份认证和传输层安全。

## Java SDKs

Next 提供两种独立 SDK。Remote SDK 通过 HTTP 调用 Service，只依赖公开 `service-api`，不依赖 Core、Engine 或具体 Provider：

稳定发行包在 `sdk/` 中附带可安装到本地 Maven Repository 的 POM/JAR，步骤见 [`sdk/README.md`](sdk/README.md)。

```java
try (var client = WePushClient.builder()
        .endpoint(URI.create("http://127.0.0.1:18990"))
        .build()) {
    var system = client.system().info();
    var providers = client.providers().list();
    var agents = client.agents().list();
    var workspace = client.workspace("ws_default");
    var runs = workspace.runs();
    var artifacts = workspace.runArtifacts(runs.getFirst().id());
}
```

Embedded SDK 则在调用方 JVM 内直接运行 Engine，显式装配所需 Provider，不启动 Service、Agent 或数据库：

```java
var store = new InMemoryExecutionStore();
try (var engine = WePushEngine.builder()
        .provider(new HttpProviderFactory())
        .resultSink(store)
        .eventSink(store)
        .build()) {
    var summary = engine.start(spec, recipients)
            .completion().toCompletableFuture().join();
}
```

从源码安装、依赖声明和完整示例见 [`sdk/README.md`](sdk/README.md) 与 [`sdk/embedded-java/README.md`](sdk/embedded-java/README.md)。`1.8.0` 发行包和独立 Java SDK 附件同时提供 Remote SDK、Embedded SDK、HTTP Provider 与标准渠道 Provider；CMPP、SMGP、SGIP、SMPP 则作为独立签名 Agent 插件发布，不进入 Embedded SDK 的默认依赖。

## 更多文档

- [部署与运维](docs/deployment-and-operations.md)：完整安装、Standalone/Server/HA、Agent Enrollment、插件 Stage/Activate/Rollback、容器方案、数据库与恢复。
- [生产可靠性与回执](docs/production-reliability.md) · [Classic 迁移](docs/classic-migration.md) · [Workspace 与 Token 管理](docs/workspace-and-token-management.md)。
- [安全漏洞私下报告](SECURITY.md) · [第三方组件说明](THIRD-PARTY-NOTICES.md) · [MIT License](../LICENSE.txt)。
