# WePush Next Changelog

本文件仅记录 `next/` 产品线；Classic 继续独立演进。

## 1.8.0 — 2026-12-28

- P0：修复 SSE 重连、分页、选择竞争、只读和离线写入；重试保持原 Dry Run 属性，精确幂等结果优先于确认有效期。
- P1：Tauri 独立连接配置、HTTPS 远程服务与按源隔离凭证；连接测试、便携后端快捷状态及安全启停。
- P2：总览、资源布局、设置和实际 API 契约搜索优化。
- P3：会话内草稿、模板和 CSV 字段预览、明确时区与安全调度、规模化合成任务及三平台发行验收。

## 1.7.4 — 2026-12-28

- Tauri Full/Lite 新装默认开启自动检查和静默签名校验下载，已有明确关闭选项保持不变。安装仍需明确确认；Web/独立 Service 保留单独的可选检查和管理员升级流程。

## 1.7.3 — 2026-12-27

- 发布改为构建一次、对同一源提交做全量回归、复用真实验证过的发行包：可信 develop CI 保存服务器、SDK、SBOM、三平台 Java Runtime 和 Full/Lite 安装包，master 同一已通过提交仅做来源门禁、其他提交仍完整测试；标签不再触发重复普通 CI。
- Release 精确核对同仓库提交 SHA、完整 CI job 成功、七组未过期产物 ID 和 GitHub SHA-256，拒绝外部分支、跳过测试、缺失或篡改产物。插件签名与双架构镜像并行，最终仍要求 30 附件、27 校验项、固定 Ed25519 验签及 GitHub 来源证明；PostgreSQL 通知总线纳入显式 CI 回归。

## 1.7.2 — 2026-12-27

- macOS Apple Silicon 的 Tauri Full/Lite 增加原生 DMG，打开后拖入 Applications 即可安装。ZIP 继续作为现有签名自动更新与备用手动安装格式；不跨版型、不改变用户数据。两种 DMG 纳入统一 SHA-256、Ed25519 签名清单及 GitHub 来源证明，发布资产从 28 增加到 30。macOS 原生 CI 从 DMG 复制安装到隔离目录后运行 Full/Lite smoke；不覆盖实际安装。

## 1.7.1 — 2026-12-27

- Tauri Desktop 正常进入主界面后及每 24 小时静默清理更新缓存：回收超过 24 小时的已安装/被替代版本下载包、残缺下载和偏好临时文件；超过 7 天的已确认更新暂存目录及失败但已成功恢复的暂存目录可自动回收。保留尚可安装的新版本、未确认或无法恢复的旧 App、业务数据及用户备份。锁定或权限不足的残留留待下一次清理，不弹窗、不扫描系统临时目录。

## 1.7.0 — 2026-12-27

- Desktop 首选 Tauri 2 + Rust + 系统 WebView，保持 React 共享前端和 Java 25 Service/Agent 不变；Electron 源码保留为回退和回归基线。
- 增加 Full（内置 Java/便携后端）和 Lite（纯桌面壳）两类发行物；区分签名更新资产，不自动跨版型或跨 Electron/Tauri 升级。
- 独立数据目录、系统安全凭据、便携后端启停、日志、离线备份恢复、原生拖拽和系统集成；通过官方校验备份显式迁移旧 Electron 数据。
- 自动检查和校验下载，固定 Ed25519 签名信任锚、同文件系统替换、失败回退；不依赖 Apple Developer ID 证书，也不等于 Apple 公证。
- 三平台原生 CI 增加 Rust 测试及 Full/Lite 原生启动、隔离业务回归；Lite 的 AI 安装及 Full 的 AI 安装均需本机 Node.js 24+。
- 继承此前未单独发行的 P3：

- 阿里云国内短信受理项的显式只读回执查询：严格关联冻结账号、收件人、模板、BizId 和时间窗口；V18 附加表记录核验结果，不改变旧 Run 状态、重试或 CSV 导出。
- 新增长稳持久化业务回归、真实隔离 Service 重启与幂等重放验证、聚合指标和告警；提供隔离 1h/24h 运行方式，不将短测试当成长稳实测。
- 扩展 Classic 四个新增渠道迁移、简单模板变量预览、停用任务及日/周固定调度；显式选择源时区，事务原子导入。
- 1.6.0 起固定可信 Ed25519 签名元数据与 SHA-256 清单、发布来源证明；验签失败停止更新；首次从旧更新器过渡须另行验证。
- 总览三分钟安全演练、常见场景模板、故障诊断和自愿反馈；无自动诊断外发、无真实送达测试或未经批准发布。
- 保持 Java 25、1.x REST/SSE、Provider SPI Major 1 与 Agent 协议 Major 1；V18 升级回滚到 1.5.0 须恢复升级前完整备份。


## 1.5.0 — 2026-12-26

### Added

- 腾讯云 SMS 3.0、华为云短信、极光推送和极光短信 Provider；Classic/Next 渠道能力及迁移矩阵。
- Run 结果增加渠道受理与送达证据解释和受控回执标识；不把受理当成送达。
- 版本化容器构建与 Compose 快速部署、Kubernetes 自建和健康监控范例。
- MCP/Skill 当前 Workspace 权限、只读查询、模拟发送、明确确认及结果解释；正式发送幂等键与确认令牌对应。
- 前端独立页面模块、组件回归、架构门禁、真实 Service MCP 验证及容器部署 CI。

### Fixed

- 便携式后端与系统服务分离的启停切换按钮、运行状态、二次确认和失败提示；停止不删除数据。
- 不确定渠道结果不再自动重发，发送截止时间包含限流等待和重试窗口；异常回归覆盖安全边界。

### Compatibility

- 保持 Flyway V17，无新增迁移；延续 Java 25、1.x REST/SSE、Provider SPI Major 1 与 Agent 协议 Major 1；独立服务回滚需恢复 1.4.0 升级前完整备份。

## 1.4.0 — 2026-12-26

### Added

- Desktop 便携后端生命周期与离线数据管理；提供校验备份/恢复、日志管理、启动偏好、端口诊断、手动升级及回滚。
- 新建推送六步向导，模拟测试全部通过后才进入正式发送确认；高级配置模式继续可用。
- 动态对象、数组和键值表单、中文提示、实时校验和变量预览；支持 Excel .xlsx、CSV/TSV/TXT、GB18030/UTF-16 与粘贴名单。
- Classic 数据库副本迁移预览、备份确认、加密导入及重复/不支持项提示；源文件保持只读。
- Workspace 创建、选择、重命名及当前身份会话，API Token 命名、角色、有效期、一次性展示和撤销。

### Fixed

- 工作区作用域 Viewer/Operator/Admin 不再由于全局管理员接口拒绝而无法加载 Web/Desktop。
- 更换模板 Provider 时不再覆盖已加载的历史消息内容；重新选择导入来源或字段映射后旧预览失效。

### Compatibility

- 沿用 Flyway V17、Java 25 与既有 REST/SSE、Provider SPI Major 1、Agent 协议 Major 1；新增能力以附加接口实现。升级前备份，独立部署回滚须恢复 1.3.3 的完整备份。

## 1.3.3 — 2026-12-26

### Added

- Desktop 新增独立于 Service 的稳定版检查、首次启用提示、每日自动检查、后台下载与进度、SHA-256 和文件大小校验、已验证缓存复用、确认后更新并重启。同步更新内置便携后端，不改变用户数据和远程服务。
- macOS Apple Silicon、Windows x64、Linux x64 安装助手采用同级备份与目录替换，等待便携后端安全关停，并在新版启动失败时恢复原程序；无法自动安装时可打开官方下载包手动处理。
- Web 可显式启用每日 Service 版本检查；独立服务器升级仍由管理员使用含备份及健康检查的升级脚本。
- CI / Release 新增三平台更新助手测试和真实 Mac Desktop 下载、安装、启动、数据与备份保留的端到端回归。

### Fixed

- macOS Desktop 的顶部标题栏空白、页面标题和侧栏安全区域恢复原生拖拽；导航、主题、搜索按钮以及窗口交通灯保持可点击。
- Service 检查严格筛选 Next 稳定标签，支持多位版本号与同版本预览转正式版；合并短时间重复请求。

### Compatibility

- 保持 Flyway V17、REST/SSE /api/v1、Provider SPI Major 1、Agent 协议 Major 1 和 Java 25，无数据库迁移；旧版需首次手动安装 1.3.3。

## 1.3.2 — 2026-12-26

### Security

- 更新 Electron、Vite、Vitest、MCP SDK、Zod、smol-toml 以及受影响的传递依赖，固定已修复版本；CI 和 Release 新增高危/严重依赖审计门禁。

### Fixed

- CI 与 Release 复用一致的 Java Runtime 打包逻辑，按安装的 Temurin 精确构建版本准备 jmods，并显式配置 jlink module path。
- Desktop 便携式 Service 通过私有子进程 stdin 控制通道安全关闭，无需网络管理接口；Windows 不再以强制终止模拟优雅关停。旧 Windows 手动后端包需升级。
- 三平台 CI 和 Release 都运行实际 Electron 业务回归：启动、HTTP 账号、消息、CSV、Dry Run、下载结果、停止、重启持久化与退出。

### Compatibility

- 不新增 Flyway 迁移，保持 V17、REST/SSE、Provider SPI、Agent 协议与 Java 25；不改变数据目录与正式发送确认机制。
- 从 1.3.1 升级前备份；回滚须恢复 1.3.1 完整备份。

## 1.3.1 — 2026-12-26

### Fixed

- Desktop 与 WebUI 复用 Classic Logo、macOS ICNS、Windows ICO 和 Web favicon；Linux 窗口图标同步统一。
- 优化亮色/暗色主题、字体、间距、窄屏布局、表单标签及键盘可访问性；搜索支持快捷键跳转，历史按钮可前进/后退。
- 连接状态与实际 Service 地址同步；修正总览每日趋势图和快速开始流程。
- 便携式 Service 托管与 Desktop 一致的 WebUI 及品牌资产。
- 补充 Web 自动化、Windows PE 资源及 Mac 原生端到端品牌验证。

### Compatibility

- 保持 Flyway V17、REST/SSE、Provider SPI、Agent 协议与 Java 25 基线，不改变数据目录或发送确认机制。
- 从 1.3.0 升级前备份；回滚恢复 1.3.0 完整备份。

## 1.3.0 — 2026-12-26

### Added

- Desktop 发行包内置独立便携式 Service 与 Java Runtime，一键启动且无需管理员权限；保留系统服务方式、独立数据目录、日志、诊断与明确安装引导。
- 新增金山云短信内置 Provider（wepush.sms.ksyun）。
- Mac 原生端到端回归加入 Release 工作流。

### Fixed

- Provider Schema 使用 application/schema+json，修复账号和消息创建时的 HTTP 406。
- 定时检测 Service 连通性，修复断线后 Connected 状态滞后；后台刷新不清空正在编辑的表单。
- Service 关闭时主动结束 SSE 长连接，避免等待默认 30 秒；首次启动无 Token 文件时不访问系统钥匙串。

### Compatibility

- 不新增 Flyway 迁移，保持 V17；REST/SSE、Provider SPI、Agent 协议和 Java 25 基线保持兼容。
- 系统 Service 数据与 Desktop 便携数据默认独立；升级前备份，回滚目标为 1.2.0。

## 1.2.0 — 2026-09-26

### Added

- 新增 Codex MCP / Skill 接入。Desktop 可一键安装 MCP 与 Skill，WebUI 和发行包提供同一个 `wepush-ai.mjs`；桥接器通过 stdio 调用用户自己的 REST API，不新开服务端口。
- 正式发送继续使用既有预览确认令牌、Idempotency-Key 和 Workspace RBAC。安装器不复制登录 Token；启用认证时由 AI 客户端环境提供 `WEPUSH_API_TOKEN`。

### Changed

- Java 构建与运行基线由 21 升级到 25。完整安装包携带 Java 25 运行时；精简包和 Java SDK 需要系统 Java 25+。
- 路线图、用户指南、部署、兼容和升级文档同步到 `1.2.0`。AI 助手接入随本版本发行附件提供。
- 自建 Server Compose 示例改用仍可匿名拉取的 `ghcr.io/coollabsio/minio:RELEASE.2025-10-15T17-29-55Z`。原先的 `quay.io/minio/minio` 标签已无法匿名拉取。

### Compatibility

- 不新增 Flyway 迁移，数据库仍为 V17。REST/SSE、Remote Java SDK、Provider SPI 和 Agent 协议保持 `1.1.0` 契约。
- 推荐通过升级前完整备份回滚到 `1.1.0`。

## 1.1.0 — 2026-08-30

### Added

- 新增 CMPP、SMGP、SGIP、SMPP 四个源码独立、Ed25519 签名的运营商短信 Provider 插件，包含协议编解码、长短信分片、本地模拟网关和连接/发送测试。
- 新增 Workspace 级 Agent 数量、活动 Run、总发送并发、Artifact 容量与默认保留期策略，并同步 REST API、Java SDK、审计和 WebUI 管理入口。
- 新增脱敏诊断包、用户手动触发的版本检查，以及 Nginx、Traefik 和 Kubernetes 自建部署模板；版本检查默认不后台运行且不发送遥测。
- 新增跨 Run 的账号认证失败熔断，支持冷却后自动恢复、管理员查看与复位。
- 新增 PostgreSQL `LISTEN/NOTIFY` 低延迟唤醒，用于待调度 Run、Agent Outbox 和 SSE Run Event；数据库轮询与持久 Outbox 继续作为正确性兜底。
- 新增 Agent Presigned Multipart Artifact 上传计划、分批 Part URL、Complete/Abort、进程失败清理和 S3 完整性校验，单 Artifact 上限扩展至 5 TiB。
- 新增亮色/暗色/跟随系统主题、低分辨率布局、键盘焦点、语义标签、颜色对比和减少动画支持。

### Changed

- 数据库由 V14 前向迁移到 V17：V15 增加 Workspace 资源策略，V16 增加账号认证熔断，V17 增加 Artifact Multipart 会话；迁移均为附加式变更。
- Agent 大文件上传在保留原单次 Presigned Put 契约的同时按大小自动选择 Multipart；Part URL 最多按 100 个一批签发，S3 10,000 Part 上限保持显式校验。
- Public Preview Notice 归档为历史预览版说明；路线图、详细设计、部署、用户、兼容和升级文档同步到 `1.1.0`。

### Fixed

- 运营商插件构建统一固定 Netty `4.1.x` 依赖线，避免 BOM 覆盖造成运行时混用不兼容版本。
- 插件发行包拒绝捆绑 Core API、Provider SPI、PF4J 和日志 API，只携带插件私有实现及运行时协议依赖。

### Security

- 诊断包对 Token、Secret、Recipient、Provider 响应和敏感配置执行结构化脱敏；版本检查必须由用户主动触发。
- 运营商插件发布流水线缺少签名私钥、公钥或 Key ID 时失败关闭，并在上传 Release Asset 前由 Agent 生产校验器重新验签。

## 1.0.0 — 2026-08-29

### Added

- 发布 1.x REST/SSE、Java SDK、Provider SPI、配置、数据库迁移和 Agent 协议兼容策略。
- 新增 V13（`0.1.0-beta.1`）到 V14 的 SQLite/PostgreSQL 无损迁移门禁，以及 Beta 成功升级和最低回滚版本记录。
- 新增 100,000 Recipient 流式执行、三平台默认卸载/显式 Purge 和稳定版发行门禁。

### Changed

- GitHub Tag 流水线对无后缀版本发布正式 Release，不再标记为 prerelease。
- macOS Upgrade 同时接受 Release 使用的 `.zip` 和已有 `.tar.gz` 归档。
- 将 macOS/Windows 不使用商业代码签名确认为长期发行边界，使用 GitHub Release、统一 SHA-256 和 SBOM 验证来源与完整性；Provider 插件仍强制 Ed25519 签名。

### Fixed

- Agent Event/Completion Outbox 在磁盘写入失败时不再提前提交内存变更，避免事件序号跳跃或误删未确认 Completion。
- Linux、macOS、Windows 卸载脚本遵循自定义安装/配置/数据目录；默认保留数据，只有显式 Purge 才删除。
- Linux、macOS、Windows 连续备份使用唯一归档名，避免同一秒内自动升级和人工备份发生文件名碰撞。

## 0.1.0-beta.1 — 2026-08-28

### Added

- 三平台统一 Standalone 安装入口、`jlink` Java Runtime 完整包和系统 Java 精简包；Windows 离线携带固定摘要的 WinSW。
- 正式 Backup/Restore、逐文件内容校验、恢复前副本、Installation Health，以及升级失败自动切回旧版本和数据。
- Desktop 本机 Service 检测/启停/日志/诊断、原生安全 Token 存储和签名 Provider 插件 Stage/Activate/Rollback。
- Playwright 浏览器 E2E、三平台 Desktop 冒烟、安装/恢复/失败升级自测和 Java 21/25 × SQLite/PostgreSQL 长稳矩阵。

### Changed

- 浏览器 Token 从持久 `localStorage` 收口为标签页 `sessionStorage`；Desktop 在系统安全存储不可用时拒绝弱持久化。
- Provider 插件 Stage 先复用 Agent 生产校验器，并按清单 `pluginId` 生成稳定激活文件名。
- Service 新增 Installation Health 组，同时检查 Flyway 当前版本和无网络 Provider Dry Run。

### Fixed

- 清理未来 JDK SQLite Native Access 警告、Agent Shade 重复模块/签名/许可证资源和基础设施测试日志依赖缺口。

## 0.1.0-alpha.4 — 2026-08-28

### Added

- 新增独立 `provider-standard` 模块，内置 SMTP Email、飞书/钉钉/企业微信群机器人、阿里云短信、微信公众号、小程序和企业微信应用消息，共 8 个真实渠道 Provider。
- 全部标准渠道提供 Account/Message/Recipient JSON Schema、SecretRef、Dry Run、实际发送、结构化错误分类和最小 WebUI 示例。
- 新增本地 SMTP/HTTP mock 契约测试，覆盖 SMTP Multipart、机器人签名与限流、阿里云 POP 签名、微信 Token 缓存及失效后单次刷新。
- 新增标准渠道 Engine 纵向测试、Service Provider Catalog 冒烟和 Agent 内置 Provider 发现测试。
- 新增《内置 Provider 指南》，记录账号、消息、Recipient、幂等、限流、重试、未知结果和 Provider Code 语义。

### Changed

- Service 与 Agent 随发行包装载全部 9 个内置 Provider；Embedded SDK 发行附件增加 `provider-standard` POM/JAR，仍由调用方显式注册所需 Provider。
- WebUI Schema Renderer 支持本地 `$ref` 和嵌套 SecretRef 默认值；Message Schema 提供可直接修改的渠道示例。
- 机器人生产请求限制到厂商官方 Webhook，阿里云和微信系 API 固定官方端点；测试端点仅对包内回环 mock 开放。

### Security

- Dry Run 不解析渠道 Secret、不获取 Access Token 且不访问网络；诊断不包含 Secret、完整远端响应或带 Token URL。
- 提交后超时、I/O 中断或远端 `5xx` 统一保守标记为 `UNKNOWN`，不自动重发可能已经送达的消息。

## 0.1.0-alpha.3 — 2026-08-27

### Added

- Account 编辑、连接测试、启停与归档；Message 新 Revision、历史、Diff、复制；Job 编辑、复制、启停与归档；Schedule 完整编辑。
- CSV/TXT 流式 Audience 导入、字段映射、预览、数据库去重、错误行 CSV 下载，以及创建或更新不可变 Snapshot。
- 正式发送影响预览和五分钟确认令牌；FAILED、UNKNOWN、UNSENT Item 可创建保留来源与冻结快照的新 Run。
- Run/资源/Schedule/审计签名游标分页、名称/状态/时间筛选，以及真实 Run 总览、活动列表、最近运行和 14 天趋势。
- Remote Java SDK 与 TypeScript Client 同步覆盖资源生命周期、分页、受众文件上传、发送确认、重发和总览。

### Changed

- WebUI 形成文件导入 → Dry Run → 正式确认 → 结果 → 失败重发闭环；Standalone 隐藏 Workspace 选择，用户自建 Server 可切换真实 Workspace。
- Message 和 Audience 内容更新创建不可变版本；已创建 Run 始终使用冻结 Snapshot。
- 启动恢复改为分批扫描待恢复 Run，避免随历史规模增长而一次性载入。

### Fixed

- 资源与审计列表契约统一为 `{items,page}`，Cursor 使用 HMAC 并绑定当前筛选条件，篡改或跨筛选复用会返回明确错误。

## 0.1.0-alpha.2 — 2026-08-27

### Added

- 新增 Embedded Java SDK：Java 应用可在本进程显式装配 Core Engine 和 Provider，无需启动 Service、Agent 或数据库。
- 新增共享/按 Run 创建的 Result、Event、Artifact Sink 生命周期模型，以及测试/小任务使用的 `InMemoryExecutionStore`。
- 发行归档和独立 Java SDK 包开始携带 Embedded SDK、Core、Provider SPI、Engine 与 HTTP Provider 的 POM/JAR。

### Changed

- HTTP Provider 纵向集成测试改为通过 Embedded SDK 公开入口执行，架构测试新增 Embedded SDK 边界约束。
- 明确 WePush Next 以用户自部署为长期产品定位，新增产品边界与分版本路线图，并将公共 SaaS、计费订阅、云 KMS/Secret Manager 和恶意公共租户物理隔离列为长期非目标。
- S3-compatible Artifact Store 的服务端加密配置收口为 `AUTO`/`AES256`/`NONE`，移除 AWS KMS 配置和请求路径。

### Fixed

- WebUI 下载 Artifact 时改用携带 Bearer Token 的认证请求，安全模式下可正常下载结果导出。
- macOS Desktop 打包会正确重命名主可执文件、保留 Electron Asar 完整性元数据，并写入 WePush 产品版本。三平台发布工作流新增打包后版本校验。

## 0.1.0-alpha.1 — 2026-08-24

首个公开预览版本。

### Added

- 独立 Core API、Provider SPI、虚拟线程执行引擎和 HTTP Provider。
- 常驻 Agent、gRPC 双向控制流、Enrollment/mTLS、Lease/Fencing、断线恢复和 Secret Envelope。
- 可安装 Service、SQLite Standalone、PostgreSQL Server/HA 基线、Local/S3 Artifact Store 和分层控制面 API。
- 独立 Java SDK、OpenAPI 文档与 TypeScript API Client。
- React WebUI 的可视化配置、运行中心、动态 API 文档与 Electron Desktop 外壳。
- Linux、macOS、Windows 安装/升级/卸载脚本以及可复现的服务端分发压缩包。
- CI 中的 SQLite、PostgreSQL、S3、架构、纵向集成、WebUI 和三平台 Desktop 门禁。

### Preview limitations

- Desktop 和安装包未使用商业代码签名或 Apple Notarization。
- 本版本不承诺 API 或数据迁移兼容性，不建议关键生产业务使用。
- 升级仍由用户手动下载并执行；本版本尚未提供品牌化安装器和稳定版运维承诺，不建设强制或托管自动更新渠道。
