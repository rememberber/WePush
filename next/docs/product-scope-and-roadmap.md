# WePush Next 产品目标、边界与路线图

- 文档状态：已确认产品方向
- 更新日期：2026-08-29
- 适用范围：`next/`

## 1. 产品定位

WePush Next 是一套开源、可下载、可安装、可由用户自行部署和运维的消息推送产品。项目的目标是让个人、团队或组织在自己控制的计算、网络、数据库和存储环境中运行 WePush，并自行掌控账号、消息、受众、运行结果、Secret 和 Artifact。

WePush 项目不运营承载用户业务数据的官方集中服务，也不把公共云平台化作为商业或技术演进方向。Standalone、用户自建 Server/HA、远程 Agent、Remote Java SDK 和 Embedded Java SDK 都服务于同一个目标：让用户在自己的环境中完成安装、集成、发送、升级、备份和恢复。

本文档是 WePush Next 产品范围和迭代优先级的主文档。架构、详细设计、ADR、实现状态和部署文档中的范围描述必须与本文一致。

## 2. 产品原则

### 2.1 用户掌控

- 用户自行选择部署主机、网络入口、数据库、对象存储和备份位置。
- 用户数据和密钥默认保存在用户控制的环境中。
- 默认安装不依赖 WePush 官方在线控制面、账号系统或托管后端。
- 除用户配置的消息 Provider、远程 Agent、对象存储和数据库连接外，运行时不产生非必要外部网络请求。
- 不采集或上传业务数据、受众数据、Secret、运行结果和使用遥测。

### 2.2 可安装、可升级、可恢复

- Standalone 必须保持低依赖、低门槛和开箱可用。
- Server/HA 必须提供清晰的用户自建参考拓扑，而不是依赖官方托管服务。
- 每次升级必须以可验证备份、版本化迁移、健康检查和明确回滚边界为前提。
- 安装、升级、备份、恢复和卸载都属于正式产品能力，不是文档外的运维责任。

### 2.3 单一管理信任域

- Workspace 用于同一个自建实例内的团队、资源和权限分组。
- Workspace RBAC、审计和数据 Scope 是正式安全边界。
- WePush 不把 Workspace 定义为公共 SaaS 租户，不承诺对互不信任或恶意租户提供进程级、数据库级或基础设施级物理隔离。

### 2.4 可控发布

- 用户决定何时下载和安装新版本，不进行强制自动更新。
- 可以提供手动触发或显式启用的版本检查，但不得成为运行前提。
- Provider 通过发行包或用户本地安装的签名插件交付，不建设官方集中插件市场。

## 3. 正式产品范围

以下能力属于 WePush Next 的长期正式范围：

- Windows、Linux 和 macOS Standalone 安装与便携运行。
- SQLite、本地 Artifact Store 和本地信封加密 Secret Store。
- 用户自建 PostgreSQL、S3-compatible Artifact Store、多 Service 和远程 Agent。
- WebUI、Desktop UI、REST/SSE API、OpenAPI、Remote Java SDK 和 Embedded Java SDK。
- Account、Message、Audience、Job、Schedule、Run、Result、Artifact 和审计管理。
- 邮件、短信、微信、企业 IM、HTTP 等 Provider 及签名插件扩展机制。
- 并发、限流、重试、暂停、恢复、取消、幂等、结果未知和失败重发语义。
- Workspace 逻辑隔离、VIEWER/OPERATOR/ADMIN 权限和 Agent 授权。
- TLS/mTLS、Secret 最小暴露、Artifact 完整性、安装包来源/校验和/SBOM 和明确签名状态；应用商业代码签名不是发布前提。
- 用户可执行的升级、备份、恢复、回滚、日志、指标和故障诊断。

PostgreSQL、S3-compatible Store 和多节点 HA 是可选的用户自建形态，不是使用 WePush 的前置条件。S3-compatible 只表示协议兼容，可以由用户在本地或私有环境中运行。

## 4. 明确且长期不做

以下能力不进入 WePush Next 路线图，也不能以“后续扩展”名义隐式引入：

- WePush 官方公共 SaaS、集中控制面或承载用户业务数据的托管平台。
- SaaS 用户自助注册、组织开户、计费、套餐、订阅、账单和支付。
- 公共租户市场、公共 Provider 市场或依赖官方账号的插件分发。
- 面向互不信任或恶意租户的进程级、数据库级、主机级物理隔离。
- 为每个 Workspace 自动创建独立数据库、集群或云资源。
- 跨区域 Active-Active 公共控制面和全球租户调度。
- AWS KMS、其他云 KMS、云 Secret Manager、HashiCorp Vault 或操作系统凭据库形式的 Service Secret Store 官方适配器。
- 强制自动更新、未经用户同意的远程配置下发和使用遥测回传。

`SecretStore`、数据库和 Artifact Store 保持端口抽象，是为了模块边界、测试和本地实现可替换性，不表示项目计划建设云厂商适配层。Service 的正式 Secret 方案是本地信封加密，Master Key 使用用户控制的受保护文件或显式注入。对象存储建议使用存储端原生 AES256 或由部署方自行管理的存储安全能力；WePush 不负责对接或管理云 KMS。

如果未来有人提出上述能力，应视为改变产品定位，而不是普通功能迭代；在当前产品方向下直接拒绝进入路线图。

## 5. 当前基线

`1.0.0` 已形成独立构建的稳定自部署产品：

- Core API、Provider SPI、虚拟线程 Engine，以及 HTTP、SMTP Email、三类群机器人、阿里云短信、微信公众号、小程序和企业微信应用消息 Provider。
- Standalone Service、SQLite、Local Artifact、Local Envelope Secret Store。
- PostgreSQL/S3-compatible Server/HA 参考拓扑和远程 Agent。
- REST/SSE、OpenAPI、Remote Java SDK 和 Embedded Java SDK。
- React WebUI、Electron Desktop 和三平台安装脚本。
- Agent Enrollment、Lease/Fencing、Secret Envelope、Artifact 上传和断线恢复。
- Account/Message/Audience/Job/Schedule 的编辑、修订、复制、启停与归档。
- CSV/TXT 流式受众导入、正式发送二次确认、失败项关联重发、分页筛选与真实总览。
- 三平台含 Java Runtime 完整包、系统 Java 精简包、统一 Standalone/高级分组件安装和离线 Windows Service Wrapper。
- 正式 Backup/Restore、Payload 文件集合与逐文件内容校验、升级 Installation Health 与失败自动回退。
- Desktop 本机 Service 运维、原生 Token 安全存储，以及签名插件 Stage/Activate/Rollback。
- 1.x REST/SSE、Java SDK、配置、数据库迁移、Provider SPI 和 Agent 协议兼容承诺。
- V13→V14 无损迁移、Beta 成功升级/失败回退、100,000 Recipient 流式执行和跨平台故障门禁。
- 浏览器 E2E、Desktop 冒烟、三平台恢复/失败升级和 Java 25 长稳矩阵。

当前稳定基线不依赖商业代码签名，不需要也不会扩大公共平台能力。后续 1.x 只在兼容边界内改进自部署体验、可靠性和 Provider 生态。

## 6. 迭代路线图

版本名称用于表达建议发布边界；如果实际版本号调整，里程碑内容和验收条件保持不变。

### 6.1 `0.1.0-alpha.2`：方向收口与当前成果发布

目标：在不扩大功能范围的前提下，修正产品边界、安全问题和发布元数据，发布当前已经完成的 Embedded Java SDK。

计划内容：

- 同步本文档所定义的产品边界到 README、架构、详细设计、ADR、实现状态和部署文档。
- 清理现有 AWS KMS 配置和实现路径，S3-compatible Store 保留原生 AES256 配置。
- 修复安全模式下 Artifact 下载未携带 Bearer Token 的问题，使用认证请求下载文件。
- 将 Embedded Java SDK、Core、Provider SPI、Engine 和 HTTP Provider POM/JAR 纳入正式发行附件。
- 更新版本号、OpenAPI、CHANGELOG、Release Notes 和 Preview Notice。
- 通过 Java、UI、SQLite、PostgreSQL、MinIO、三平台 Desktop 和发行归档门禁。

验收条件：

- 文档不再把云 KMS、外部 Secret Manager 或公共 SaaS 描述为未来产品增量。
- 安全模式下可以完成 Run、生成结果导出并成功下载 Artifact。
- `alpha.2` 发行附件包含 Remote 和 Embedded 两种 Java SDK。
- Standalone 默认不依赖任何官方在线服务。

### 6.2 `0.1.0-alpha.3`：日常使用闭环

目标：让普通用户不编写 JSON、不直接调用 API，也能完成完整发送和结果处理。

状态：已完成（2026-08-27）。

已交付内容：

- Account 编辑、连接测试、启停和归档。
- Message 编辑并生成新 Revision、历史查看、Diff 和复制。
- Audience CSV/TXT 流式导入、字段映射、预览、去重、错误行下载和新 Snapshot。
- Job 编辑、复制、启停和归档；Schedule 支持完整编辑。
- 正式发送前展示 Provider、账号、受众数量、策略、并发、限速和预计执行规模，并要求二次确认。
- 从 FAILED、UNKNOWN 和 UNSENT Item 创建有来源关联的新 Run。
- Run、资源和审计日志增加游标分页、名称、状态和时间筛选。
- 总览、活动 Run、最近运行和趋势全部接入真实数据。
- Standalone 隐藏不必要的 Workspace 复杂度；Server UI 支持真实 Workspace 选择。

验收结果：

- 集成测试已覆盖 UI 背后的 CSV 导入、去重、错误行下载、Dry Run、正式确认发送、结果查看和失败项重发 API 链路。
- 集成测试直接断言 Message/Audience 更新后，既有 Run Snapshot 仍保存原内容和原 Audience Snapshot ID。
- Run、资源、Schedule 和审计使用最多 100 条的签名 Cursor Page；启动恢复也按 100 条批次扫描，不再无界载入历史 Run。

### 6.3 `0.1.0-alpha.4`：真实消息渠道

目标：在 HTTP Provider 之外建立可实际使用的消息渠道组合。

状态：已完成（2026-08-28）。

已交付内容：

- `wepush.email.smtp`：无认证或账号认证 SMTP，支持 NONE/STARTTLS/TLS、文本/HTML Multipart、Reply-To、CC/BCC。
- `wepush.bot.feishu`、`wepush.bot.dingtalk`、`wepush.bot.wecom`：固定官方 Webhook、厂商签名、常用消息类型、Raw JSON 和本地安全限流。
- `wepush.sms.aliyun`：用户自有 AccessKey、POP HMAC-SHA1 签名、模板变量、`OutId` 追踪和业务错误映射。
- `wepush.wechat.official`、`wepush.wechat.mini`、`wepush.wecom.app`：用户自有 App/Corp 凭据、Session Token 缓存、失效后单次安全刷新，以及任意受支持业务 Payload。
- 全部 Provider 随 Service、Agent 和发行包内置；Embedded SDK 仍要求调用方显式选择 Provider。
- WebUI 通过实时 Schema 渲染 SecretRef 和消息默认示例；配置、Recipient 和最小验证步骤见[《内置 Provider 指南》](provider-guide.md)。

验收结果：

- 每个 Provider 都提供 Account、Message、Recipient JSON Schema、SecretRef、结构化字段校验、Dry Run 和真实发送。
- Provider 模块使用本地 SMTP/HTTP mock 覆盖协议、签名、Token 刷新、错误分类、响应上限和 Secret 不解析 Dry Run；不依赖真实第三方账号。
- Engine 纵向测试通过 ServiceLoader 发现并逐一执行 8 个标准渠道；Service 和 Agent 测试断言完整 9 Provider Catalog。
- 重试、幂等、限流、未知结果和 Provider Code 映射已按渠道记录；提交后不确定失败不会自动重发。
- 生产实现固定厂商官方端点，只有包内测试构造器允许回环 mock；远端响应和带 Token URL 不进入诊断。

Classic 与 Next 可以复用业务需求、测试数据和验收经验，但不建立共享源码依赖。

### 6.4 `0.1.0-beta.1`：自部署运维成熟

目标：让用户能够长期、可预测地安装和维护 WePush，而不依赖项目维护者远程介入。

状态：已完成（2026-08-28）。

已交付内容：

- 提供一体化 Standalone 安装体验，并保留便携包和高级分组件安装。
- 提供包含 Java Runtime 的完整发行包，同时保留使用系统 Java 的精简包。
- Windows 发行包离线携带经过校验的 Service Wrapper，不在安装时临时下载。
- Desktop 检测本地 Service，并提供启动、停止、日志和连接诊断入口。
- 增加正式 Restore 工具和备份内容校验。
- 升级后自动执行 Readiness、数据库版本和最小 Dry Run 验证；失败时切回旧版本并给出恢复指引。
- UI 支持本地上传、验证、Stage、Activate 和 Rollback 签名 Provider 插件。
- Desktop 使用本机安全存储保存 UI Token；浏览器默认只在会话范围保存 Token。
- 增加浏览器 E2E、Desktop 冒烟、安装/升级/恢复和长时间运行测试矩阵。
- 清理 JDK 未来兼容警告、Shade 重复资源和发行依赖技术债。

验收条件：

- Windows、Linux 和 macOS 均能在文档支持的离线条件下完成 Standalone 安装。
- 从上一预览版本升级失败时，用户数据不丢失并可恢复旧版本运行。
- 备份恢复后数据库、Master Key、Artifact、Agent Identity、Journal 和 Outbox 一致。

验收结果：

- Release 流水线在 Linux、macOS、Windows 分别用 JDK 25 `jlink` 生成完整包；精简包保留系统 Java 路径，Windows 两种包都离线携带固定摘要的 WinSW 2.12.0。
- 统一安装入口在安装后检查 Installation Health；该健康组同时断言 Flyway 当前版本和内置 HTTP Provider 的本地无网络 Dry Run。
- 三平台运维自测创建代表数据库、Master Key、Artifact、Agent Identity、Journal、Event/Completion Outbox 和插件的快照，验证文件集合/逐文件摘要、完整恢复，以及强制新版本健康失败后旧版本/数据回退。
- Desktop IPC 只允许固定的服务、插件和安全存储操作；浏览器 E2E 断言 Token 不进入 `localStorage`，Desktop 三平台包执行启动冒烟。
- Java 25 × SQLite/PostgreSQL 的定时长稳矩阵，以及 JDK Native Access 和 Shade 重复资源清理进入发行门禁。

### 6.5 `1.0.0`：稳定发行

目标：对自部署用户提供明确的兼容性、安全和运维承诺。

状态：已完成（2026-08-29）。

已交付内容：

- 明确 API、配置和数据库迁移兼容策略。
- 至少支持从最近一个 Beta 无损升级，并记录最低可回滚版本。
- 三平台安装、升级、备份、恢复和卸载自动化验收通过。
- 大受众、长时间任务、断网重连、磁盘不足、进程崩溃和 Agent 失联测试通过。
- 核心 Provider 具备稳定的限流、幂等、错误分类和重试语义。
- macOS 和 Windows 发行物明确保持未使用商业代码签名；通过项目 GitHub Release、统一 SHA-256、SBOM 和未签名告知建立可验证交付，更新仍由用户主动触发。
- 默认运行不存在未声明的外部网络依赖或数据回传。
- 安全、部署、升级、恢复、Provider 开发和用户指南完整且相互一致。

验收结果：

- `0.1.0-beta.1` OpenAPI 忽略版本号后保持精确一致，Beta 配置键逐项进入自动兼容门禁。
- SQLite 和 PostgreSQL 都从 V13 创建用户数据后迁移到 V14，并验证原数据、版本和兼容元数据。
- Linux、macOS、Windows 运维自测覆盖成功升级、失败自动回退、完整恢复、默认卸载保留数据和显式 Purge。
- Core 自动执行 100,000 Recipient 流式任务；Agent 测试覆盖断网重放、进程崩溃后的 UNKNOWN、Outbox 上限和模拟磁盘写失败。
- Java 25 × SQLite/PostgreSQL 长稳、浏览器 E2E、三平台 Desktop 启动和发行归档验证进入 CI/Release 门禁。

### 6.6 `1.1.0`：自部署治理与 Provider 生态

目标：在保持 1.x 兼容承诺、默认离线和用户自建边界的前提下，增强运营商短信接入、Server 资源治理、故障诊断、HA 唤醒、大 Artifact 和 WebUI 使用体验。

状态：已完成（2026-08-30）。

已交付内容：

- 将 CMPP、SMGP、SGIP 和 SMPP 实现为独立签名 Provider 插件；可以参考 Classic 的业务需求和测试经验，但不建立源码或构建依赖。
- 增加 Workspace 级 Agent 数量、并发 Run、总发送并发、Artifact 容量和默认保留期策略，并在 API、SDK、WebUI、调度与运行入口执行一致门禁。
- 提供可下载的脱敏诊断包、更多用户自建部署模板，以及默认关闭、仅由用户手动触发的版本检查。
- 增加跨 Run 的账号认证失败熔断；在 PostgreSQL Server/HA 中以 `LISTEN/NOTIFY` 优化新 Run、Agent 命令和 SSE 事件唤醒，同时保留数据库轮询和 Outbox 作为正确性事实源。
- 将 Agent Artifact 上传从单次 Presigned Put 扩展为可恢复的 Presigned Multipart Plan；原有单次上传契约继续兼容。
- 增加暗色主题，改善低分辨率布局、键盘操作、可见焦点、语义标签和颜色对比。

验收条件：

- 四种运营商协议均有独立插件包、协议编解码、连接测试、Dry Run、错误分类、边界校验和本地模拟网关测试；未安装插件时不增加 Service/Agent 核心依赖。
- Workspace 配额在单 Service 和多 Service 竞争下都不会超发；拒绝结果可诊断且进入审计，策略更新保持向后兼容。
- 诊断包不包含 Token、Secret、完整 Recipient 或未脱敏 Provider 响应；版本检查不会后台运行或回传遥测。
- 跨 Run 熔断可自动恢复和由管理员安全复位；丢失 PostgreSQL 通知时轮询仍能推进所有状态。
- Agent 可上传超过 1 GiB 的 Artifact，支持分片重试、Complete/Abort、SHA-256/大小校验和进程失败清理。
- WebUI 在亮色/暗色、1366×768 和键盘操作下通过自动化与人工验收，关键文本和控件满足既定对比度要求。
- OpenAPI、Remote Java SDK、配置、数据库迁移和 Agent 协议变更满足 1.x 兼容策略，并通过 Java、UI、SQLite、PostgreSQL、MinIO、Desktop 与发行归档门禁。

验收结果：

- 四种运营商协议均以独立 Maven/PF4J 模块构建，签名包由 Agent 生产校验器验签；本地网关测试覆盖登录、短短信和中文长短信，核心发行物不增加这些协议依赖。
- V15 Workspace Policy 在 Agent 注册、Run 创建/领取、总发送并发、Artifact 创建和保留期清理入口执行；API、SDK 和 WebUI 提供一致的查看与更新能力。
- 脱敏诊断、手动版本检查、Nginx/Traefik/Kubernetes 模板、V16 跨 Run 认证熔断及管理员复位已经交付。
- PostgreSQL 对待调度 Run、Agent Outbox 和 Run Event 发布通知，所有订阅者继续保留周期扫描、持久 Outbox 和事件游标恢复。
- V17 记录 Multipart 会话；Agent 支持分批获取 Part URL、重试、Complete/Abort、完整性检查与孤儿清理，S3 单对象上限为 5 TiB。
- WebUI 的主题、低分辨率、键盘焦点、语义和减少动画进入类型检查、组件测试、构建与浏览器 E2E 门禁。

### 6.7 `1.2.0`：AI 助手接入与 Java 25

目标：在不改变 1.x HTTP、数据库和 Agent 协议的前提下，让用户用自己的 AI 客户端操作已部署的 WePush，并把运行基线统一到 Java 25。

状态：已完成（2026-09-26）。

已交付内容：

- Desktop 一键安装 Codex MCP 与 Skill，WebUI 和发行包提供同一个 `wepush-ai.mjs`。桥接器由 AI 客户端以 stdio 启动，只调用用户自己的 REST API。
- 查询、创建草稿、Dry Run、预览确认后的正式发送，以及结果查询和运行控制。正式发送继续要求确认令牌、幂等键和 Workspace 权限；安装器不复制登录 Token。
- Java 构建与运行基线升级到 25。完整包携带 Java 25 运行时；精简包和 Java SDK 要求系统 Java 25+。

验收结果：

- 不新增 Flyway 迁移，OpenAPI 在忽略版本号后保持既有兼容摘要。
- AI 安装、连接和工具调用进入安装器测试；发行归档包含 `ai/wepush-ai.mjs`。
- 浏览器 E2E 覆盖设置页的 AI 助手接入入口。

### 6.8 `1.3.0`：Desktop 便携式后端与首次使用

- 完整 Desktop 发行包提供独立便携式 Service 和 Java 25 Runtime，无需管理员权限即可一键启动。
- 保留系统服务模式，明确安装、诊断和启动路径；不覆盖既有系统 Service 数据。
- 新增金山云短信 Provider，修复 Schema 请求内容协商、断线状态、SSE 停机及首次钥匙串访问。
- macOS 原生端到端冒烟用例覆盖从首次启动、配置和 CSV 到 Dry Run、导出及断线提示。

### 6.9 `1.3.1`：品牌统一与 UI 体验

- 复用 Classic 品牌静态素材，统一 Desktop 系统图标、Web Logo 与 favicon。
- 改善页面导航、快捷搜索、主题、表单、趋势图和窄屏布局；便携式 Service 提供同一套 WebUI。
- 保持 V17、API、Agent 和 Java 25 兼容边界，原生及浏览器回归覆盖品牌资源与 Dry Run。

### 6.10 `1.3.2`：P0 安全及质量门禁

- 修复 UI/AI 依赖告警，固定已修复依赖版本；CI/Release 增加高危和严重告警门禁。
- 复用三平台 Runtime 打包流程，匹配 Temurin JDK 的 jmods；三平台真实 Desktop 端到端测试覆盖 Dry Run、CSV 下载、退出及持久化。
- Desktop 自有便携后端通过私有 stdin 控制通道实现安全关停，保持 V17、API、Agent 和 Java 25 兼容边界。

### 6.11 `1.3.3`：Desktop 安全更新和窗口交互

- Desktop 与内置便携后端作为同一发行包更新；支持显式启用的每日检查和后台下载、SHA-256 校验、确认后安装、原版备份和启动失败恢复。Web 可选自动检查连接的 Service，独立 Server/Agent 仍由管理员升级。
- 恢复 macOS 窗口标题与空白区拖拽，交互控件保持可点击；扩展三平台更新助手门禁和 Mac 真实原生更新回归。
- 不新增数据库迁移或改变 REST/SSE、Provider SPI 与 Agent 协议。旧版本先手动安装一次 1.3.3。

### 6.12 `1.4.0`：P1 普通用户产品闭环

- Desktop 便携式后端的首次启动、登录启动偏好、冲突诊断、日志轮转、离线完整数据备份与校验恢复，以及安全手动升级/失败回退；明确与系统服务离线迁移边界。
- 新建推送六步向导：渠道、账号、消息、受众、模拟测试和正式发送确认，保留高级模式并阻止不明确的重复发送。
- Schema 复杂字段可视化、中文字段说明、实时校验及变量预览；导入 Excel、粘贴名单及常见中文/Unicode 编码，服务端负责验证、去重和快照。
- Classic 数据副本只读迁移，预览与备份确认，明确不支持/重复项，不修改 Classic 原文件、不创建发送任务。
- Workspace 创建、切换、重命名与 API Token 角色/有效期/撤销闭环；修复作用域身份因全局管理请求而无法初始化页面的问题。
- 验收须覆盖真实 Desktop/Service Dry Run、浏览器向导与权限操作、离线备份/恢复失败路径、迁移 fixture 及三平台发行；保持 1.x API 兼容与自部署产品边界。

### 6.13 `1.5.0`：P2 渠道、集成与运维

- 优先补齐腾讯云 SMS 3.0、华为云短信、极光推送与极光短信；按实际配置和签名协议测试，建立 Classic/Next 渠道兼容矩阵，不承诺旧模板或所有 27 种消息类型自动迁移。
- 明确 Dry Run、渠道受理、真实送达与不确定结果边界；仅依据明确、可核对的回执作送达判断。覆盖批量名单和网络、恢复、限流、重发等异常，禁止因不确定结果盲目重发。
- 提供版本化容器镜像、Compose 快速部署、Kubernetes 自建模板及健康监控示例；保留现有裸机发行物和备份升级路径。
- 丰富自建 MCP/Skill 只读查询、模拟发送、可解释错误与严格正式发送确认；不绕开 Workspace 权限。
- 拆分大型前端入口，增强组件回归、依赖安全及发布门禁；更新部署、Provider、AI 和兼容文档。
- 验收：全部新增能力基于隔离数据及模拟渠道测试，真实桌面流程通过 Mac/Windows/Linux CI，容器部署验证通过后发布。禁止真实发送、弱化安全、修改 Classic 或引入公共平台与遥测。

### 6.14 `1.6.0`（P3，合并进入 1.7.0）：P3 真实可用、长期稳定

- 渠道验收：固定官方端点、明确提交和送达语义、可认证的只读回执查询与关联核验；从受理状态到送达状态以可靠证据为准，不因缺少回执自动重发。提供真实账号单条验收清单，但不得自动使用用户凭据或收件人。
- 长期稳定：扩展真实隔离环境的业务长稳、断网/进程重启/异常恢复/模拟休眠时间跳跃回归，提供一小时和自建 24 小时压力运行方式，关注队列积压、UNKNOWN、失败率、Agent 离线及资源边界。
- Classic 迁移：支持有明确兼容关系的新增渠道、简单变量模板转换预览、任务和调度迁移；默认停用，备份后确认，不执行旧脚本、不触发任何真实运行。
- 发行安全：增强版本化的签名清单、可验证构建来源、自动更新的固定信任边界及篡改测试；仍不强制商业应用签名或自动更新。新增平台按真实用户需求和可验证构建支持推进。
- 新用户体验：将无投递练习、常见场景和快速教程放到首次使用入口，提供明确的故障诊断与自愿反馈，不回传遥测。
- 验收：合成数据自动化、三平台实际桌面/容器 CI、数据库 V18 升级和回滚边界；真实厂商账号与物理设备验证需另行授权，长稳框架可完成但具体时长必须记录实跑结果。真实长稳及送达以实跑证据为准。

## 7. 优先级规则

后续任务使用以下顺序决策：

1. 数据安全、发送正确性和可恢复性问题优先于新增功能。
2. 安装、升级、备份和恢复优先于公共平台能力。
3. 完整用户闭环优先于一次增加大量 Provider。
4. 每个 Provider 的可验证质量优先于渠道数量。
5. Standalone 简单体验优先，同时保持用户自建 Server/HA 的清晰路径。
6. 默认离线、自包含和无遥测优先于依赖外部控制服务的便利性。

## 8. 完成定义

路线图中的功能只有同时满足以下条件才算完成：

- 有明确的用户场景、权限行为和失败语义。
- API、Schema、SDK 和 UI 同步更新。
- 单元、契约、集成或 E2E 测试覆盖与风险匹配。
- 不泄露 Secret、受众数据和敏感 Provider 响应。
- Standalone 不增加未声明的在线依赖。
- Server/HA 仍可由用户在自己的环境中部署和恢复。
- 安装、升级和数据迁移影响已经记录。
- 用户指南、部署文档、实现状态和 CHANGELOG 同步更新。

## 9. 规划维护

- 每次版本发布后更新本文件的完成状态和下一里程碑。
- 新功能进入实现前必须确认它属于第 3 节正式范围，且不违反第 4 节长期非目标。
- 产品范围与其他文档冲突时，先按本文纠正文档，再开始实现。
- 任何会把 WePush 变成官方托管公共平台的提案，均视为产品定位变更，不进入普通需求评审。

## 1.7.0：Tauri 桌面迁移

复用 Next React 和 Java Service/Agent，原生桥采用 Rust/Tauri 2；Full/Lite 独立发行、Electron 离线备份迁移、签名更新同版型选择和失败恢复。保留 Electron 回归基线及 Classic 独立性。须验证三平台原生包、数据生命周期和升级边界；发行以 GitHub Release 和验签门禁为准。见 [迁移与验证](tauri-migration.md)。
