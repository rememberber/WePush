# WePush Next

WePush Next 是与 Classic 完全独立的新产品线。Classic 与 Next 可以按需拥有重复代码，彼此不建立共享业务源码依赖；Next 复用 Classic 品牌静态素材。

> 产品定位：WePush Next 是开源、可下载、可安装、由用户自行部署和运维的消息推送产品。项目不建设官方公共 SaaS、注册计费订阅、公共租户平台或云 KMS/Secret Manager 集成。正式范围和分版本计划见[《产品目标、边界与路线图》](docs/product-scope-and-roadmap.md)。

> 当前版本：`1.8.0`（待正式发行）。当前公开稳定下载：`1.7.4`。[下载 `next-v1.7.4`](https://github.com/rememberber/WePush/releases/tag/next-v1.7.4)。Desktop 与安装包按项目约定不使用商业代码签名；下载后必须验证同一 Release 中的 [`SHA256SUMS`](https://github.com/rememberber/WePush/releases/download/next-v1.7.4/SHA256SUMS)。发行边界和升级承诺见 [`UNSIGNED-NOTICE.md`](UNSIGNED-NOTICE.md)、[《兼容性策略》](docs/compatibility-policy.md)、[《升级与回滚指南》](docs/upgrade-guide.md)与 [`docs/releases/1.7.4.md`](docs/releases/1.7.4.md)。

第一次下载和使用请从[《WePush Next 对外使用指南》](docs/user-guide.md)开始。渠道账号、模板、Recipient、SecretRef、限流和错误语义见[《内置 Provider 指南》](docs/provider-guide.md)，渠道与旧版迁移范围见[Classic/Next 兼容矩阵](docs/classic-next-channel-matrix.md)，受理、送达与异常处理见[生产可靠性指南](docs/production-reliability.md)。

`1.5.0` 聚焦渠道补齐、可靠性、容器部署、AI 助手工作流及工程质量，并优化便携式和系统后端独立启停体验。`1.4.0` 新增新建推送向导、可视化复杂表单、Excel/粘贴导入、Classic 安全迁移以及便携后端和 Workspace/Token 管理；延续 `1.3.3` 的 Desktop 自动检查与安全更新、Web 可选 Service 检查和 macOS 窗口拖拽修复；继续沿用 `1.3.2` 的依赖安全、统一构建门禁、三平台业务回归与便携式后端关停。继续保留 `1.3.1` 的 Classic 品牌与交互优化、`1.3.0` 的 Desktop 便携式后端和 Codex MCP / Skill 接入，支持查询和创建资源、空跑、授权发送及运行控制，快速配置见下方「AI 助手接入」。

## 1.8.0：开发候选 · 任务可靠性与桌面连接

- 运行中心修复终态 SSE 重连风暴、分页覆盖和过期请求；只读或断开连接时暂停写入，切换身份/工作区隔离数据。已提交的重试可安全幂等恢复；Dry Run 的后端重试保持模拟模式，未知结果先核验。
- Tauri Full/Lite 支持命名连接配置（本机、远程 HTTPS），独立绑定凭证；本机启动、停止、备份和更新与远程 Service 生命周期隔离。
- 总览优先指标与近期 Run，安全演练可折叠；紧凑资源列表、真实 OpenAPI 搜索和只读调试、设置分类。
- 向导保留会话内草稿、模板与 CSV 预览；新建调度默认停用，明确时区和下次执行预览。增加规模化合成 Dry Run、恢复和原生发行门禁。

当前公开下载仍为上方 1.7.4；1.8.0 发行后才更新稳定下载地址。详见 [1.8.0 候选说明](docs/releases/1.8.0.md)。

## 1.7.4：默认自动检查与静默下载

Tauri Full/Lite 默认开启自动检查与静默校验下载，已关闭的选项保持不变，安装仍需明确确认。

### 延续 1.7.3 的发行流程提速及 macOS DMG 安装

同一 Git commit 的完整 CI 通过后，直接晋升已通过原生回归的发行物，不再为 master 和标签重复构建；签名校验与三平台测试要求不降低。

macOS Apple Silicon Full/Lite 推荐下载 [Full DMG](https://github.com/rememberber/WePush/releases/download/next-v1.7.4/wepush-next-desktop-tauri-1.7.4-macos-arm64.dmg) / [Lite DMG](https://github.com/rememberber/WePush/releases/download/next-v1.7.4/wepush-next-desktop-tauri-lite-1.7.4-macos-arm64.dmg)，双击并将应用拖入 Applications。ZIP 保留为签名自动更新和备用手动安装格式；其他平台不变。无 Apple Developer ID/公证，遵循系统提示。详见 [1.7.4 发行说明](docs/releases/1.7.4.md)。

## 1.7.1：更新残留静默清理

Desktop 正常启动后及每 24 小时在后台清理过期安装包、下载残片及已确认更新留下的旧程序与临时文件。保护未完成回滚、现有业务数据及用户备份；不联网、不弹窗、不提权。详见 [1.7.1 发行说明](docs/releases/1.7.1.md)。

## 1.7.0：Tauri 桌面客户端

- Tauri 2 / Rust / 系统 WebView 取代默认 Electron 桌面壳，共用 React 界面与 Java 25 Service；Classic 不受影响。
- Full 内置便携后端与 Java，Lite 仅包含客户端，可连接已运行的本地 Service 或选取独立解压的后端。
- 更新包使用独立名称和版型识别，签名校验后才允许确认安装；从 Electron 首次迁移需手动安装并显式恢复离线备份，Token 重新授权。
- Tauri 需要 Windows WebView2 或 Linux WebKitGTK 4.1；macOS 使用系统 WKWebView。AI 安装需要本机 Node.js 24+；正常桌面推送无需额外 Node。
- [迁移、构建、验证指南](docs/tauri-migration.md) · [1.7.0 版本说明](docs/releases/1.7.0.md)。

## P3 能力随 1.7.0 交付

原 1.6.0 候选未单独发行，以下能力随 1.7.0 一同交付：

- 阿里云国内短信的官方只读回执核验（新增 V18 附加数据库表）；受理不等于送达，缺少可信证据仍为 UNKNOWN。
- 生产长稳演练与聚合告警：提供 1h/24h 隔离运行方式，实际时长及测试结果必须单独记录。
- 四个新增渠道的兼容 Classic 迁移、简单变量预览、默认停用任务与明确时区的日/周调度迁移。
- 固定官方 Ed25519 信任锚、发行签名清单与 GitHub 构建来源证明；新更新器验签失败就拒绝下载或安装。
- 三分钟安全演练、场景模板、脱敏诊断和自愿反馈入口。

[P3 验收清单](docs/p3-acceptance.md) · [三分钟上手](docs/quickstart-3min.md) · [长稳与监控手册](docs/stability-runbook.md) · [发行与更新安全](docs/release-security.md)。正式发行以 GitHub Release 及签名清单为准。

## 快速体验：个人或团队

- **个人 Desktop**：下载对应平台的完整 Desktop 包，解压，启动便携后端，打开六步推送向导，先模拟测试再决定是否正式发送。
- **本地服务器**：下载完整 Service 包（内置 Java 25）安装，关闭 Desktop 后仍可持续调度。
- **Docker / Kubernetes**：采用固定版本的公开镜像 `ghcr.io/rememberber/wepush-next-service:1.7.4` 与 `ghcr.io/rememberber/wepush-next-agent:1.7.4`（Linux amd64/arm64），详见[容器部署指南](docs/deployment-and-operations.md)。
- **已有 Classic**：先保存完整数据副本，使用 [Classic 迁移](docs/classic-migration.md) 预览；不要把旧数据库直接覆盖到 Next。

## 下载与安装

正式发行物统一位于 [`next-v1.7.4` GitHub Release](https://github.com/rememberber/WePush/releases/tag/next-v1.7.4)：

| 使用方式 | 选择的发行物 |
| --- | --- |
| 推荐的 Standalone 安装 | 与操作系统、架构匹配的 `wepush-next-1.7.4-<os>-<arch>` 完整包，已包含 Java Runtime |
| 已有 Java 25+ 或分组件部署 | `wepush-next-1.7.4.tar.gz` 或 `wepush-next-1.7.4.zip` 精简包 |
| Desktop 便携式使用 / 连接既有 Service | 与操作系统、架构匹配的 `wepush-next-desktop-tauri-1.7.4-<os>-<arch>`（包含便携后端和 Java Runtime） |
| Desktop Lite | `wepush-next-desktop-tauri-lite-1.7.4-<os>-<arch>`（纯客户端，使用独立后端） |
| Java 集成 | `wepush-next-java-sdk-1.7.4.zip` |
| 运营商短信 Agent 插件 | `wepush-provider-{cmpp,smgp,sgip,smpp}-1.7.4.zip` 及 `wepush-provider-trusted-key-1.7.4.env` |

下载后先验证 [发行签名元数据](docs/release-security.md) 与 `SHA256SUMS`。安装运营商插件时，还必须校验信任公钥文件及各插件的旁路 `.sha256`；不要从插件 ZIP 或第三方页面获取替代公钥。完整资产说明和升级步骤见 [`1.7.4` Release Notes](docs/releases/1.7.4.md)。

完整包解压后执行统一 Standalone 安装入口：

```bash
# Linux / macOS
sudo ./install/install.sh
```

```powershell
# Windows 管理员 PowerShell
Set-ExecutionPolicy -Scope Process Bypass
& .\install\install.ps1
```

安装完成前会检查 Service Readiness、Flyway 数据库版本和本地 Provider Dry Run。需要便携运行或已有 Java 25+ 时，可选择精简包；分组件部署仍可直接使用 `install/<os>/install.* service|agent|all`。

对于希望容器化自建的用户，提供指定版本的 Service/Agent 镜像、Compose 快速部署及 Kubernetes 模板，见[部署与运维](docs/deployment-and-operations.md)。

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

## 验证 Java 工程

```bash
cd next
./mvnw verify
```

完整构建、三平台安装、Server/HA、Agent Enrollment、插件升级和恢复步骤见 [`docs/deployment-and-operations.md`](docs/deployment-and-operations.md)。安全问题请按 [`SECURITY.md`](SECURITY.md) 私下报告。

## Desktop 首次启动（便携式后端）

个人电脑建议使用 Desktop 发行包内的便携式后端：打开应用，在首页点击 **启动便携式后端**，等待连接成功，再配置 Provider、消息和受众。不需要管理员权限，也不会注册系统服务。

- 如果 Desktop 没有内置后端，从官方发行页下载与系统、CPU 架构和 Desktop 版本相匹配的完整后端包（包含 lib/wepush-next-service.jar 与 runtime/bin/java 或 java.exe），解压后在首页点击 **选择已解压后端包**。精简包需要本机 Java 25+。
- 便携式后端只监听本机回环地址（127.0.0.1:18990），使用 Desktop 用户数据目录下独立的 portable-service 数据库、密钥和日志。不会读取系统 Service 的配置或数据库。请保留该目录，不要将它与系统 Service 的数据混用。
- 在设置的本机 Service 面板，同一便携式后端按钮可启动或安全停止后端，显示实时运行状态；系统服务的启停入口独立。Desktop 退出时会停止自己启动的后端；需要无人值守调度、退出 Desktop 后持续运行，请选用正式系统服务安装方式。如果已安装系统服务，Desktop 优先使用系统服务，不同时启动便携式实例。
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

从源码安装、依赖声明和完整示例见 [`sdk/README.md`](sdk/README.md) 与 [`sdk/embedded-java/README.md`](sdk/embedded-java/README.md)。`1.5.0` 发行包和独立 Java SDK 附件同时提供 Remote SDK、Embedded SDK、HTTP Provider 与标准渠道 Provider；CMPP、SMGP、SGIP、SMPP 则作为独立签名 Agent 插件发布，不进入 Embedded SDK 的默认依赖。

## `1.5.0` 已交付基线

- Desktop 首次提供自动检查、可选后台下载、SHA-256 校验、用户确认安装、旧程序备份和启动失败恢复；macOS 原生拖拽区域修复。Web 可选 Service 自动检查。

- 依赖安全修复、高危/严重审计、三平台共享 Java Runtime 与原生业务回归门禁；Desktop 自有便携后端私有控制通道安全关停。

- Desktop/Web 统一 Classic Logo、favicon 和系统应用图标；支持快捷搜索、导航历史、改进的主题、紧凑布局、运行趋势图和动态表单。便携式 Service 提供同一套 WebUI。

- Core API、Provider SPI、虚拟线程 Engine，以及 HTTP、SMTP Email、飞书/钉钉/企微机器人、阿里云/金山云/腾讯云/华为云短信、微信公众号、小程序、企业微信应用消息及极光推送/短信 Provider；CMPP、SMGP、SGIP、SMPP 以四个独立签名插件交付。
- Agent Protocol、Protobuf/gRPC 双向控制流、Sequence/Fencing Runtime、持久 Journal、加密 Secret Envelope、远端 Core 执行适配与常驻 Agent 包。
- Service 分层、SQLite/PostgreSQL/Flyway、Workspace 资源治理、跨 Run 账号认证熔断、资源编辑/不可变修订/分页、流式 Audience Import、正式发送确认、关联重发、真实总览、Agent 注册/心跳/持久 Lease、信封加密 Secret Store、Result/Command/Artifact 持久化、SSE，以及可切换的内嵌/远端执行器。
- PostgreSQL `LISTEN/NOTIFY` 低延迟唤醒、结构化脱敏诊断包、手动及显式启用的自动版本检查、Nginx/Traefik/Kubernetes 自建模板，以及 Agent Presigned Multipart Artifact（最大 5 TiB）。
- 相互独立的 Remote Java SDK、Embedded Java SDK 和 TypeScript API Client。
- React WebUI、亮色/暗色/跟随系统主题、低分辨率和键盘可访问性、动态 Provider/SecretRef Schema、渠道消息示例、资源生命周期、CSV/TXT 导入、Dry Run/正式确认/结果/失败重发闭环、真实 Workspace 和运行总览、动态 API 文档、Electron 安全外壳和共享前端 packages。
- Codex MCP / Skill 接入：Desktop 一键安装，WebUI 与发行包提供 `wepush-ai.mjs`；正式发送仍走既有确认令牌和 Workspace 权限。
- Java 25 构建与运行基线；完整包内置 Java 25 运行时，精简包和 Java SDK 需要系统 Java 25+。
- 一体化 Standalone/离线 Windows 安装、含 Java Runtime 完整包、正式备份恢复、升级健康门与自动回退；Desktop 提供本机 Service 运维、系统安全 Token 存储和签名插件 Stage/Activate/Rollback。
- 架构、单元、契约、浏览器 E2E、Desktop 冒烟、三平台安装/恢复/失败升级以及定时长稳矩阵。

产品范围和迭代优先级以 [`docs/product-scope-and-roadmap.md`](docs/product-scope-and-roadmap.md) 为准；模块边界和实现细节以 [`docs/architecture-and-high-level-design.md`](docs/architecture-and-high-level-design.md)、[`docs/detailed-design.md`](docs/detailed-design.md)、[`docs/implementation-status.md`](docs/implementation-status.md)、[`docs/deployment-and-operations.md`](docs/deployment-and-operations.md) 及 [`docs/adr/`](docs/adr/) 为准。

### 版本更新

Tauri Desktop 与内置便携后端默认开启自动检查、后台校验下载，在「设置 → 版本更新」可随时关闭，安装仍需明确确认；独立 Web/Service 支持可选自动版本检查与管理员安全升级。详见[升级与回滚指南](docs/upgrade-guide.md)。
