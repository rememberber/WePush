<a href="https://gitee.com/zhoubochina/WePush">
 <img alt="WePush-Logo" src="https://gitee.com/zhoubochina/WePush/raw/master/screen_shoot/logo-128.png">
</a>
  
# WePush 
> 专注批量推送的小而美的工具  

[![star](https://gitee.com/zhoubochina/WePush/badge/star.svg?theme=gvp)](https://gitee.com/zhoubochina/WePush/stargazers)
[![GitHub stars](https://img.shields.io/github/stars/rememberber/WePush.svg)](https://github.com/rememberber/WePush)
[![GitHub release](https://img.shields.io/github/release/rememberber/WePush.svg)](https://github.com/rememberber/WePush/releases)
[![GitHub license](https://img.shields.io/github/license/rememberber/WePush.svg)](https://github.com/rememberber/WePush/blob/master/LICENSE.txt)

<a href="https://hellogithub.com/repository/dd22b383e37a4dedb7d2774363796c74" target="_blank"><img src="https://api.hellogithub.com/v1/widgets/recommend.svg?rid=dd22b383e37a4dedb7d2774363796c74&claim_uid=0UhXFJvP9ndHtiB" alt="Featured｜HelloGitHub" style="width: 250px; height: 54px;" width="250" height="54" /></a>

## 产品线与版本选择

WePush 采用 Classic 与 Next 双轨发展。两条产品线彼此独立，允许按各自需要演进和拥有重复代码；Next 不会影响 Classic 的安装与使用。

| 产品线 | 当前定位 | 适合场景 | 入口 |
| --- | --- | --- | --- |
| WePush Classic | 稳定桌面客户端 | 微信、短信、邮件、HTTP 等成熟批量推送场景 | [Classic 5.4.1 下载](https://github.com/rememberber/WePush/releases/tag/v5.4.1) |
| WePush Next | `1.8.0` Stable | 三平台离线自部署、1.x 兼容承诺、Service/Agent、资源治理、AI 助手接入、可恢复运维、WebUI/Desktop 与可扩展 Provider | [Next 1.8.0 下载](https://github.com/rememberber/WePush/releases/tag/next-v1.8.0) |

当前源码的 Classic 与 Next 均要求 JDK 25+ 构建；不含运行时的发行包及 Java SDK 要求 Java 25+。完整安装包内置 Java 25 运行时。

### Next 3 分钟快速体验（1.8.0）

| 本机系统 | Desktop Full（含 Java 和便携后端） | Desktop Lite（纯客户端） |
| --- | --- | --- |
| macOS Apple Silicon | [下载 DMG（推荐）](https://github.com/rememberber/WePush/releases/download/next-v1.8.0/wepush-next-desktop-tauri-1.8.0-macos-arm64.dmg) · [ZIP](https://github.com/rememberber/WePush/releases/download/next-v1.8.0/wepush-next-desktop-tauri-1.8.0-macos-arm64.zip) | [DMG](https://github.com/rememberber/WePush/releases/download/next-v1.8.0/wepush-next-desktop-tauri-lite-1.8.0-macos-arm64.dmg) · [ZIP](https://github.com/rememberber/WePush/releases/download/next-v1.8.0/wepush-next-desktop-tauri-lite-1.8.0-macos-arm64.zip) |
| Windows x64 | [下载 ZIP](https://github.com/rememberber/WePush/releases/download/next-v1.8.0/wepush-next-desktop-tauri-1.8.0-windows-x64.zip) | [下载](https://github.com/rememberber/WePush/releases/download/next-v1.8.0/wepush-next-desktop-tauri-lite-1.8.0-windows-x64.zip) |
| Linux x64 | [下载 TAR.GZ](https://github.com/rememberber/WePush/releases/download/next-v1.8.0/wepush-next-desktop-tauri-1.8.0-linux-x64.tar.gz) | [下载](https://github.com/rememberber/WePush/releases/download/next-v1.8.0/wepush-next-desktop-tauri-lite-1.8.0-linux-x64.tar.gz) |

1. 首次从 Electron 升级请先阅读 [Tauri 迁移指南](next/docs/tauri-migration.md)。下载并核对签名元数据和同一 [Release 的 SHA256SUMS](https://github.com/rememberber/WePush/releases/download/next-v1.8.0/SHA256SUMS)，macOS 双击 DMG 拖入 Applications（或解压 ZIP）；Windows/Linux 解压打开 Desktop。
2. Full 点击 **启动便携式后端**；Lite 连接现有本机 Service，或在设置 → 连接与身份添加远程 HTTPS Service。等待 **Service 已连接**。
3. 使用 **新建推送** 向导选择渠道，准备账号、消息和受众，先执行 **Dry Run**，核对结果。Dry Run 不会投递真实消息。
4. Full 需要退出或维护本机数据时，在设置的本机 Service 面板点击 **停止便携式后端**，或正常退出应用；数据会保留。退出远程连接不会停止独立 Service。

[完整用户指南](next/docs/user-guide.md) · [渠道兼容矩阵](next/docs/classic-next-channel-matrix.md) · [Classic 迁移指南](next/docs/classic-migration.md)

团队自建：Service 与 Agent 提供公开的多架构 OCI 镜像，可使用 Docker Compose 或 Kubernetes；发布版本为固定标签 `ghcr.io/rememberber/wepush-next-service:1.8.0` 与 `ghcr.io/rememberber/wepush-next-agent:1.8.0`。安装、认证、备份与升级请参阅[部署与运维](next/docs/deployment-and-operations.md)。

### AI 助手接入：Codex、MCP 与 Skill

Classic 和 Next 均支持让 Codex 等 AI 助手使用 WePush。可一键安装 Codex MCP + Skill、仅安装 Skill，或生成通用 stdio MCP 配置给其他兼容客户端。两版独立实现，安装名称不同，可以同时使用。

此功能随 Classic 当前发行版和 Next `1.2.0` 提供。更早的 Next `1.1.0` 及不含该入口的旧 Classic 安装包需要升级后再使用。

| 版本 | 接入入口 | MCP / Skill 名称 | 主要能力 |
| --- | --- | --- | --- |
| Classic | **应用 → AI 助手接入** | `wepush-classic` | 查询已有任务、查看发送预览、空跑、授权发送、查询进度与历史 |
| Next | **设置 → AI 助手接入** | `wepush` | 发现渠道与 Schema、查询资源、创建消息/受众/任务、空跑、授权发送、查询结果与控制运行 |

**快速开始：**

1. 在 WePush 中配置渠道账号。Classic 还需保存消息、人群和任务；Next 需启动 Service 并核对 Service URL 与 Workspace。
2. 在 Classic 或 Next Desktop 的接入页面点击 **一键接入 Codex**，再重新连接 Codex MCP，必要时重启 Codex。Classic 使用自带运行时；Next Tauri 的 AI 接入需本机 Node.js 24+，一般推送无需 Node.js。
3. 让助手先查询并空跑任务，例如：“用 WePush Classic 列出任务，空跑任务 1，并告诉我结果。”正式发送前核对预览中的消息与人群，按用户授权执行，再查询实际运行结果。

使用 Next WebUI 时，在接入页面下载安装器并执行页面生成的命令，需要 Node.js 24+。仅使用 Skill 可点击 **仅安装 Skill**；其他支持 stdio MCP 的客户端可使用 Classic 的 **复制通用 MCP 配置** 或 Next Desktop 的 **导出通用 MCP 配置**。

- **Classic 执行范围：**已保存的手动固定线程任务，线程数 1～100，关闭任务的结果邮件提醒；使用期间保持 Classic 运行。账号、消息、人群及任务的编辑仍在 Classic 界面完成。
- **Next 运行要求：**保持 Service 可达；启用认证后，在 AI 客户端环境中设置 `WEPUSH_API_TOKEN`。安装器不复制登录 Token，调用遵循已有 Workspace 权限。
- **发送防重：**正式发送使用预览确认令牌和请求编号；超时后查询原运行，重试时复用原请求编号与参数，结果不明时不自动重发。

安装目录、客户端配置、完整工具列表及排错说明见 [Classic 接入指南](docs/classic-ai-integration.md) 和 [Next 接入指南](next/docs/ai-integration.md)。

### WePush Next Stable

Next 是位于 [`next/`](next/) 的完整新架构产品线，包含 Core Engine、Provider SPI、可安装 Service、远程 Agent、Remote/Embedded Java SDK、React WebUI 和 Tauri Desktop。`1.7.0` 在 1.5.0 基线上继承 P3，并切换为原生轻量外壳；保持 1.x API 与 Agent 协议兼容，新数据库 V18 回滚须恢复升级前备份。

Next 的长期定位是由用户自行下载、安装、部署和运维的开源产品。项目不建设承载用户业务数据的官方公共 SaaS，不提供注册、计费、订阅或公共租户平台，也不规划云 KMS/Secret Manager 集成。用户可以在自己的环境中运行 Standalone，或自行搭建 Server/HA 和远程 Agent。

#### 1.8.0：任务可靠性、桌面多连接与工作流

运行中心终态事件流停止、分页保持；Tauri Full/Lite 按源隔离本机与远程 HTTPS 凭证，远程服务不受桌面启停影响。向导草稿保护、CSV 与模板预览、默认停用调度、紧凑资源列表和可搜索 OpenAPI。详见 [1.8.0 发行说明](next/docs/releases/1.8.0.md)。

#### 1.7.4：默认自动更新，保留用户选择

Tauri Full/Lite 默认开启自动检查及后台验签下载；已有关闭选择持续生效，安装仍需明确确认。独立 Web/Service 不会自动停机。详见 [1.7.4 发行说明](next/docs/releases/1.7.4.md)。

#### 1.7.3：发行流程提速，保留 macOS DMG 安装

同一 Git commit 的完整 CI 通过后，直接晋升已通过原生回归的发行物，不再为 master 和标签重复构建；签名校验与三平台测试要求不降低。

Full/Lite 均提供 DMG，打开后把 WePush Next 拖到 Applications 即可安装。已有 Tauri 客户端保留签名 ZIP 自动更新，两个 DMG 同样纳入发行签名和校验清单。详见 [1.7.3 发行说明](next/docs/releases/1.7.3.md)。

#### 1.7.1：更新残留静默清理

Tauri 主界面正常加载后以及持续运行每 24 小时，自动回收过期更新下载和已明确完成的安装残留，不干扰更新或回滚，不触碰业务数据与备份。详见 [1.7.1 发行说明](next/docs/releases/1.7.1.md)。

#### 1.7.0：轻量 Tauri 桌面

默认 Desktop 改为 Tauri 2 + Rust + 系统 WebView，复用 React 前端与 Java 25 后端。提供 Full（含便携后端）与 Lite（仅客户端）；独立数据目录、明确的离线备份迁移、安全签名更新。Electron 源码保留为回退基线；旧用户首次转换需手动安装，Classic 不受影响。AI 助手安装需要系统 Node.js 24+。详见 [Tauri 迁移与验证指南](next/docs/tauri-migration.md)。

#### P3：并入 1.7.0 的可靠性与安全能力

原 1.6.0 候选未单独发行，以下 P3 能力随 1.7.0 一同交付：

- **回执核对**：支持阿里云国内短信官方只读回执查询，按已受理消息的冻结账号、号码、模板和 BizId 核验，区分送达/送达失败/未知。不自动重发未知结果。
- **生产长稳**：增加队列积压、失败率、UNKNOWN、Agent 离线和采样失效监控；提供 1 小时定时测试与 24 小时隔离验收方案。
- **Classic 迁移**：补齐四个新渠道的兼容映射、静态模板变量预览、停用任务和部分日/周调度迁移，时区必须明确。
- **发行安全**：从 1.7.0 开始固定官方 Ed25519 公钥验签，绑定版本、源码提交及 SHA-256 清单，并提供 GitHub 构建来源证明。
- **用户体验**：新增三分钟安全演练、系统告警/订单通知模板、诊断与自愿反馈入口。

实际厂商送达、1h/24h 长稳、物理设备休眠与新增平台支持均以实际验证证据为准。

- [P3 里程碑和验收条件](next/docs/product-scope-and-roadmap.md)
- [P3 可重复验收清单](next/docs/p3-acceptance.md) · [三分钟上手教程](next/docs/quickstart-3min.md) · [稳定性运行手册](next/docs/stability-runbook.md) · [发行安全](next/docs/release-security.md)

#### `1.5.0` 重点更新

- 补齐腾讯云 SMS 3.0、华为云短信、极光推送和极光短信，提供 Classic/Next 渠道兼容矩阵。
- 明确渠道受理不等于真实送达，完善异常恢复和限流/重发验证。
- 版本化容器部署、Compose/Kubernetes 与健康监控示例；保留现有独立安装包。
- 完善 AI 助手只读查询、模拟发送、错误解释与正式发送确认。
- 拆分前端主入口并加强测试门禁；便携式与系统后端启停独立显示、状态明确。

#### `1.4.0` 及此前的重要更新

- 六步新建推送向导：选择渠道、配置账号、编辑消息、添加受众、Dry Run、明确确认正式发送；保留高级模式。
- 复杂 Provider 动态表单、实时校验、变量预览，支持 Excel、CSV/TSV/TXT、多编码及名单粘贴。
- Desktop 便携后端数据与工具管理，安全备份、恢复、手动升级及离线迁移；Classic 数据副本迁移助手。
- Workspace 创建、切换和重命名，API Token 角色、有效期与撤销；按身份加载可访问的资源。

- Desktop 支持可选每日自动检查与后台下载，校验后确认安装并重启；程序备份及启动失败回滚，不擅自更新远程 Service。1.3.2 及更早版本需先手动安装一次 1.3.3 或更新版本。
- Web 提供可选 Service 版本检查；macOS 顶部及侧栏窗口拖拽区恢复，按钮保持正常交互。

- 修复已知依赖安全告警，新增高危/严重审计门禁，统一 CI 与 Release 三平台 Runtime 构建和原生回归。
- 便携式 Service 使用私有进程控制通道安全关停，Windows 不再以强制终止代替优雅关停。

- Desktop 与 WebUI 复用 Classic Logo、应用图标和 favicon；优化浅/深色主题、快捷搜索、导航历史、响应式布局、表单与运行趋势。

- Desktop 自带便携式后端和 Java Runtime，首次使用一键启动，无需管理员权限；也支持系统服务安装与运维。
- 新增金山云短信 Provider，修复 Schema 406、断线状态和 SSE 优雅停机。

- Desktop 一键安装 Codex MCP 与 Skill；WebUI 和发行包提供 `wepush-ai.mjs`。正式发送仍使用预览确认、幂等键和 Workspace 权限。
- 保持 Java 25 运行基线。完整包携带 Java 25 运行时；精简包和 Java SDK 需要系统 Java 25+。
- 不新增数据库迁移。运营商插件、Workspace 资源治理、脱敏诊断、跨 Run 熔断、PostgreSQL 通知、Multipart Artifact 和 WebUI 主题继续可用。

#### Next 组件

| 组件 | 主要职责 | 形态与边界 |
| --- | --- | --- |
| [Core / Engine](next/core/) | 执行批量任务，管理并发、重试、暂停、恢复、取消、结果与运行事件 | 纯 Java 无界面执行内核，不直接提供网络 API，也不依赖 Service、UI 或具体 Provider |
| [Provider SPI / Provider](next/providers/) | 定义消息渠道扩展契约，负责账号校验、消息渲染和实际发送 | Core 只面向 SPI；内置 14 个 Provider（HTTP 及 13 个标准渠道），另有 [CMPP/SMGP/SGIP/SMPP 独立签名插件](next/plugins/) |
| [Service](next/service/) | 提供配置、调度、运行控制、Secret、Artifact、审计、REST/SSE、OpenAPI 和 Agent 控制面 | 可前台运行或安装为 Linux systemd、macOS launchd、Windows Service；本机模式可内嵌 Core Engine |
| [Agent](next/agent/) | 在独立主机接收 Lease，使用 Core Engine 执行任务并回传事件、结果和 Artifact | 可独立安装，通过 gRPC 主动连接 Service；本机内嵌执行时不需要 Agent |
| [Remote Java SDK](next/sdk/sdk-java/) | 让 Java 应用通过强类型客户端调用远程 Service API | 已实现；只依赖公开的 `service-api` 契约，不依赖 Core、Engine 或具体 Provider |
| [Embedded Java SDK](next/sdk/embedded-java/) | 让 Java 应用在自己的进程内直接装配 Core Engine 和选定 Provider，无需启动 Service | `1.5.0` Java SDK 附件包含 HTTP 与标准渠道 Provider；业务应用仍须显式选择 |
| [WebUI](next/ui/apps/web/) | 提供可视化配置、任务与调度、运行中心、Agent 观察和动态调试 API 文档 | TypeScript + Vite + React，可由 Service 直接托管，也可在开发环境独立运行 |
| [Desktop UI](next/ui/apps/desktop/) | 提供与 WebUI 一致的桌面管理体验和安全 Electron 外壳 | 内置便携式 Service 与 Java Runtime（独立子进程），也可管理已安装系统 Service；使用系统安全存储保存 Token |

当前典型调用关系为：`WebUI / Desktop UI / Remote Java SDK → Service API → Service → 内嵌 Core Engine`；远程执行时则由 `Service → Agent → Core Engine → Provider` 完成发送。进程内集成使用 `业务 Java 应用 → Embedded Java SDK → Core Engine → Provider`，不经过 Service。

第一次使用请从[《WePush Next 对外使用指南》](next/docs/user-guide.md)开始。macOS/Windows 发行物按项目约定不使用商业代码签名，请只从 [`next-v1.8.0` GitHub Release](https://github.com/rememberber/WePush/releases/tag/next-v1.8.0) 下载，并使用同一 Release 中的 [`SHA256SUMS`](https://github.com/rememberber/WePush/releases/download/next-v1.8.0/SHA256SUMS) 校验完整性。

- [Next 项目说明](next/README.md)
- [产品目标、边界与路线图](next/docs/product-scope-and-roadmap.md)
- [Next 内置 Provider 指南](next/docs/provider-guide.md)
- [Classic / Next 渠道兼容矩阵](next/docs/classic-next-channel-matrix.md)
- [生产可靠性与回执](next/docs/production-reliability.md)
- [架构与概要设计](next/docs/architecture-and-high-level-design.md)
- [详细设计](next/docs/detailed-design.md)
- [部署与运维](next/docs/deployment-and-operations.md)
- [`1.5.0` Release Notes](next/docs/releases/1.5.0.md)
- [`1.3.1` Release Notes](next/docs/releases/1.3.1.md)
- [`1.3.0` Release Notes](next/docs/releases/1.3.0.md)
- [`1.2.0` Release Notes](next/docs/releases/1.2.0.md)
- [`1.1.0` Release Notes](next/docs/releases/1.1.0.md)
- [1.x 兼容性策略](next/docs/compatibility-policy.md)
- [升级与回滚指南](next/docs/upgrade-guide.md)
- [`1.0.0` Release Notes](next/docs/releases/1.0.0.md)
- [`0.1.0-beta.1` Release Notes](next/docs/releases/0.1.0-beta.1.md)

## WePush Classic

Classic 是现有稳定客户端，继续在仓库原有目录中独立维护和演进。

Classic 5.4.0：保留原 WePush 首页，新增独立工作台，优化五步推送体验、任务与导入安全、响应式布局和本地维护能力。升级前请阅读 [产品使用与迁移说明](docs/classic-product-guide.md)。

Classic 5.1.5 同步升级主要 Java 依赖、传递依赖及构建插件至核验过的稳定版本，并替换历史邮件、文件编码检测和 GUI 运行时依赖。数据库及渠道兼容边界见 [Classic 依赖升级说明](docs/classic-dependency-upgrade.md)。

Classic 5.1.5 起提供**重启自动更新**：签名与 SHA-256 校验、独立助手原子替换、失败回滚及旧文件静默清理。首先从旧版手动安装 5.1.5；后续 macOS 官方可写应用、Windows/Linux 官方用户目录便携版均可在新版就绪后点击「重启安装新版本」。系统安装器管理的版本仍使用官方安装包手动升级，不绕过权限。更新不会自动进行实际推送，不覆盖业务数据。详见[Classic 自动更新与发布约定](RELEASE_CONVENTIONS.md#classic-515-起的安全重启更新)。

### 支持的平台
Windows • Linux • macOS

### 目前已经支持的消息类型
+ 模板消息-公众号  
+ 模板消息-小程序  
+ 订阅消息-小程序  
+ 微信客服消息（文本、图文、图片、语音、视频、音乐、小程序卡片）
+ 微信企业号/企业微信消息  
+ 企业微信小程序通知消息
+ 小程序统一服务消息  
+ 钉钉 
+ 飞书群自定义机器人（文本、富文本、消息卡片、原始 JSON；支持签名校验）
+ 金山云短信（[配置说明](docs/ksyun-sms.md)）
+ 阿里云短信  
+ 阿里大于模板短信  
+ 腾讯云短信  
+ 华为云短信  
+ 百度云短信 
+ 又拍云短信  
+ 七牛云短信  
+ 云片网短信  
+ 网易云信短信  
+ 榛子云短信  
+ Luosimao短信  
+ 极光短信  
+ 极光推送  
+ E-Mail
+ HTTP请求（单次、批量、压测）

### 功能&亮点
1. 支持自定义消息内容并批量推送  
2. 支持变量消息（可实现根据发送目标用户不同每条消息内容不一样）
3. 支持消息编辑、预览、消息管理  
4. 支持通过文件导入用户（txt、csv、excel）  
5. 支持通过MySQL导入用户  
6. 支持微信公众号全员推送  
7. 支持微信全家桶消息（公众号、小程序、企业号）
8. 支持各种粒度的定时推送  
9. 支持推送历史管理和失败重新推送  
10. 支持多账号管理和切换（微信） 
11. 支持各种搜索、导入、导出  
12. 小而美的可视化界面，支持亮暗多种外观风格  
13. 支持全局字体字号设置  
14. 支持推送结果邮件通知  
15. 支持一键接入 Codex MCP / Skill，供 AI 助手查询任务、空跑校验和按授权发送（[接入说明](docs/classic-ai-integration.md)）
……

### 截图速览
![Overview](assets/screen_shoot/1.png)
![Overview](assets/screen_shoot/2.png)
![Overview](assets/screen_shoot/3.png)
![Overview](assets/screen_shoot/4.png)
![Overview](assets/screen_shoot/5.png)
![Overview](assets/screen_shoot/7.png)
![Overview](assets/screen_shoot/6.png)
![Overview](assets/screen_shoot/theme.png)

### 安装文件下载

[WePush Classic 5.4.1 官方 GitHub 下载](https://github.com/rememberber/WePush/releases/tag/v5.4.1) · [Gitee 历史版本镜像](https://gitee.com/zhoubochina/WePush/releases)

### 使用到的一些小技术点
+ Java  
+ Java Swing  
+ 线程池  
+ 连接池（HTTP：按通道/账号共享 OkHttp 连接池）
+ HTTP/2（ALPN 自动协商，并自动回退 HTTP/1.1）
+ 定时任务  
+ SQLite  
+ MyBatis  

### Classic HTTP 性能对照

Classic 默认使用 HTTP/2 + HTTP/1.1 自动协商，任务结束时会在日志中输出协议命中、新建/复用连接、429 以及 p50/p95/p99 耗时。可用同一批数据强制 HTTP/1.1 作为对照组：

```bash
java -Dwepush.http.protocol=http1 -jar WePush.jar
```

并发上限默认沿用全局最大线程数，也可按消息类型覆盖（`<msgType>` 为消息类型数值）：

```bash
java -Dwepush.http.maxConcurrency.<msgType>=20 -jar WePush.jar
```

### 遇到的麻烦和挑战
+ Swing界面不好控制，导致需要投入较多精力和耐心
+ 工作过于饱和，经常到半夜很晚才挤出一点时间
+ 要做的事情有很多，比如WePush中间件及其附属的集消息中心、通知报警、任务、批量、重试、统计等于一身的方便部署的Web管理应用
+ 陪家人时间变少或无
+ 锻炼身体时间变少或无
+ 越来越发现需要不断学习源码和底层的重要性

### 特别感谢
[WxJava](https://gitee.com/binary/weixin-java-tools)  
[Hutool](http://hutool.cn/)  
[FlatLaf](https://www.formdev.com/flatlaf/)  

### 开发&构建

https://gitee.com/zhoubochina/WePush/wikis/build

### 使用帮助

https://gitee.com/zhoubochina/WePush/wikis/help  
QQ交流群：
<p align="left">
  <a href="https://gitee.com/zhoubochina/WePush/wikis/help">
   <img alt="WePush" src="https://gitee.com/zhoubochina/WePush/raw/master/screen_shoot/wepush-qq-group.png" height="200" >
  </a>
</p>

### 鼓励&赞赏  
**如果WePush对您有所帮助或便利，  
欢迎对我每天下班和周末时光的努力进行肯定，  
您的赞赏将会给我带来更多动力**
<p align="left">
  <a href="https://gitee.com/zhoubochina/WePush">
   <img alt="WePush" src="https://gitee.com/zhoubochina/WePush/raw/master/screen_shoot/wx-zanshang.jpg">
  </a>
</p>
