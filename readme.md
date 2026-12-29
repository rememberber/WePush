<a href="https://github.com/rememberber/WePush">
  <img alt="WePush Logo" src="screen_shoot/logo-128.png" width="96">
</a>

# WePush

> 专注批量推送的小而美的开源工具。让消息模板、目标人群、批量发送和执行结果更容易管理。

[![Classic 5.4.2](https://img.shields.io/badge/Classic-5.4.2-blue.svg)](https://github.com/rememberber/WePush/releases/tag/v5.4.2)
[![Next 1.8.0](https://img.shields.io/badge/Next-1.8.0-green.svg)](https://github.com/rememberber/WePush/releases/tag/next-v1.8.0)
[![GitHub stars](https://img.shields.io/github/stars/rememberber/WePush.svg)](https://github.com/rememberber/WePush)
[![Gitee stars](https://gitee.com/zhoubochina/WePush/badge/star.svg?theme=gvp)](https://gitee.com/zhoubochina/WePush/stargazers)
[![MIT License](https://img.shields.io/github/license/rememberber/WePush.svg)](LICENSE.txt)

<a href="https://hellogithub.com/repository/dd22b383e37a4dedb7d2774363796c74" target="_blank"><img src="https://api.hellogithub.com/v1/widgets/recommend.svg?rid=dd22b383e37a4dedb7d2774363796c74&claim_uid=0UhXFJvP9ndHtiB" alt="Featured｜HelloGitHub" width="250" height="54" /></a>

## 选择适合自己的版本

WePush Classic 与 WePush Next 是独立演进的两条产品线，可以同时安装，不共享业务数据。它们均由用户自行运行，使用自己的渠道账号，不依赖 WePush 官方公共 SaaS、不提供代发或计费订阅。

| | WePush Classic · 5.4.2 | WePush Next · 1.8.0 |
| --- | --- | --- |
| 推荐给 | 希望在电脑上直接管理和批量推送消息的用户 | 希望轻量桌面、自建 Web 服务、定时任务、分布式 Agent 或 API 集成的用户 |
| 应用形态 | Java Swing + FlatLaf 独立桌面软件 | Tauri 轻量桌面、WebUI、独立 Service/Agent、Java SDK |
| 数据存储 | 本机 SQLite | 独立便携数据库，或用户自建 Service 数据库 |
| 渠道 | 27 项消息类型，包含历史渠道 | 14 个内置 Provider，另有 4 个可选独立签名运营商短信插件 |
| AI 接入 | MCP / Skill：`wepush-classic` | MCP / Skill：`wepush` |
| 文档 | [Classic 使用指南](docs/classic-product-guide.md) | [Next 产品说明](next/README.md) · [快速体验](next/docs/quickstart-3min.md) |
| 稳定发行 | [Classic 5.4.2](https://github.com/rememberber/WePush/releases/tag/v5.4.2) | [Next 1.8.0](https://github.com/rememberber/WePush/releases/tag/next-v1.8.0) |

从 Classic 迁移到 Next 前，请先阅读[渠道兼容矩阵](next/docs/classic-next-channel-matrix.md)及[Classic 迁移指南](next/docs/classic-migration.md)。不要混用两版数据库。

## 下载与安装

| 系统 | Classic 5.4.2 | Next Full 1.8.0（内置 Java 和便携后端） | Next Lite 1.8.0（纯客户端） |
| --- | --- | --- | --- |
| macOS Apple Silicon | [DMG](https://github.com/rememberber/WePush/releases/download/v5.4.2/WePush-5.4.2-mac-apple-silicon.dmg) | [DMG（推荐）](https://github.com/rememberber/WePush/releases/download/next-v1.8.0/wepush-next-desktop-tauri-1.8.0-macos-arm64.dmg) | [DMG（推荐）](https://github.com/rememberber/WePush/releases/download/next-v1.8.0/wepush-next-desktop-tauri-lite-1.8.0-macos-arm64.dmg) |
| macOS Intel | [DMG](https://github.com/rememberber/WePush/releases/download/v5.4.2/WePush-5.4.2-mac-intel.dmg) | 暂无原生桌面包 | 暂无原生桌面包 |
| Windows x64 | [EXE](https://github.com/rememberber/WePush/releases/download/v5.4.2/WePush-5.4.2-windows-x64.exe) · [便携 ZIP](https://github.com/rememberber/WePush/releases/download/v5.4.2/WePush-5.4.2-windows-x64.zip) | [ZIP](https://github.com/rememberber/WePush/releases/download/next-v1.8.0/wepush-next-desktop-tauri-1.8.0-windows-x64.zip) | [ZIP](https://github.com/rememberber/WePush/releases/download/next-v1.8.0/wepush-next-desktop-tauri-lite-1.8.0-windows-x64.zip) |
| Linux x64 | [DEB](https://github.com/rememberber/WePush/releases/download/v5.4.2/WePush-5.4.2-linux-x64.deb) · [RPM](https://github.com/rememberber/WePush/releases/download/v5.4.2/WePush-5.4.2-linux-x64-1-64.rpm) · [便携 TAR.GZ](https://github.com/rememberber/WePush/releases/download/v5.4.2/WePush-5.4.2-linux-x64.tar.gz) | [TAR.GZ](https://github.com/rememberber/WePush/releases/download/next-v1.8.0/wepush-next-desktop-tauri-1.8.0-linux-x64.tar.gz) | [TAR.GZ](https://github.com/rememberber/WePush/releases/download/next-v1.8.0/wepush-next-desktop-tauri-lite-1.8.0-linux-x64.tar.gz) |

[更多下载格式、Service、SDK 和历史版本](download.md)。

- macOS：打开已验证的 DMG，将应用拖入 Applications。Next 的 Full/Lite 签名 ZIP 同时保留用于手动备用安装和应用内更新。
- Windows：Classic 可使用安装器或个人目录便携版。Next 解压完整目录后运行客户端，需系统 WebView2 Runtime。
- Linux：Classic 提供安装器及便携版。Next 解压后运行，需 WebKitGTK 4.1 与 GTK 3。
- Classic 官方完整安装包与 Next Full 内置 Java 25，日常使用无需自行安装 Java；Lite 连接已有后端。源码构建、精简 Java 包与 Java SDK 需要 Java 25+。Next 的 AI 接入另需 Node.js 24+。

**安全下载：**两版均提供独立签名的自动更新机制。首次手动安装只从准确版本的官方 GitHub Release 下载。Next 先按[发行安全指南](next/docs/release-security.md)验证固定 Ed25519 公钥签名及同版 SHA-256 清单，再核对安装包；Classic 普通安装器可通过 GitHub 构建来源证明核验，签名更新清单仅覆盖对应 OTA 包。macOS/Windows 未使用商业代码签名或 Apple 公证，遵循系统安全提示，不要关闭 Gatekeeper、SIP 或系统安全机制。

## WePush Classic

稳定、独立的桌面客户端，保留原 WePush 首页和五步推送流程，并新增工作台、渠道搜索、导入校验、任务与历史保护、维护工具。5.4.2 升级 FlatLaf 至 3.8.1，保持现有界面及默认 macOS Dark 风格，自动检查更新和后台静默验签下载默认开启；已有的明确关闭选择保持不变，安装仍需确认重启。

![Classic 5.4.1 原生桌面：按分类搜索和收藏消息渠道](assets/screenshots/classic-5.4.1/channels-dark.png)

### 快速上手：先演练，后正式发送

1. 打开「工作台 → 体验示例」。该离线演练使用虚构收件人与本地模板，不创建任务、不连接渠道、不发送消息。
2. 按「选择消息类型 → 设置账号 → 编辑消息 → 准备目标人群 → 推送任务」完成实际配置，核对变量渲染、导入字段、重复项和无效记录。
3. 先点击任务的「空跑测试」核对内容与人数。空跑不真实发送；正式发送前必须明确确认账号、内容及受众。
4. 查看执行记录。只对明确未接受且经核对的失败记录重试；未知结果先核对，不盲目重新发送。

[完整使用、备份、恢复与迁移说明](docs/classic-product-guide.md) · [Classic AI 接入指南](docs/classic-ai-integration.md)

### 功能亮点

- 批量发送与变量模板，消息编辑、预览与管理；支持多账号、文件（TXT、CSV、Excel）、MySQL 等人群导入。
- 手工与定时任务，暂停、执行记录及经核对的失败重试；任务执行中不允许升级重启。
- 分组渠道、收藏、搜索、全局主题与字号，推送结果邮件通知。
- 本地凭据保护，备份、恢复与迁移副本；用户数据独立于更新程序。

当前 27 项消息类型按以下类别提供。历史渠道的接口供给及资格由渠道方决定，旧接口或不可用渠道不代表仍可正式发送。详细能力见[渠道矩阵](next/docs/classic-next-channel-matrix.md)。

| 类别 | 主要渠道 |
| --- | --- |
| 微信 | 公众号模板、订阅、客服消息及优先模式，小程序订阅、历史模板和统一服务消息，企业微信 |
| 企业协作 | 钉钉、飞书群机器人（文本、富文本、消息卡片、原始 JSON，可校验签名） |
| 短信 | 阿里云、腾讯云（旧版与 3.0）、华为云、金山云、百度云、又拍云、七牛云、云片网、网易云信、榛子云、Luosimao、极光短信及运营商协议 |
| 其他 | 极光推送、SMTP E-Mail、HTTP 请求（单次、批量、压测） |

<details>
<summary>Classic 5.4.1 更多界面：工作台、浅色主题与空跑记录</summary>

![Classic 原生工作台和离线演练入口](assets/screenshots/classic-5.4.1/workbench-dark.png)
![Classic 浅色主题与渠道选择](assets/screenshots/classic-5.4.1/channels-light.png)
![Classic 合成任务空跑完成，两条模拟记录，实际发送为零](assets/screenshots/classic-5.4.1/dry-run-dark.png)

</details>

以上均为 5.4.1 精确发行源码的原生合成验收截图，不包含真实业务数据；[截图来源与复现说明](docs/readme-screenshots.md)。[历史界面截图（2023）](docs/classic-screenshot-history.md)仍保留。

### 更新与维护

5.1.5 起提供签名验证、独立助手、原子替换、失败回滚、安全静默清理。5.1.4 或更早版本请先退出旧应用并手动安装当前正式版 5.4.2。官方可写 macOS 应用及用户目录 Windows/Linux 便携版可使用「重启安装新版本」；系统安装器管理的版本或权限受限时请手动升级。不跨版本覆盖业务数据。升级前先另存备份，详见[Classic 自动更新与发布约定](RELEASE_CONVENTIONS.md#classic-515-起的安全重启更新)。

## WePush Next

由 Core Engine、Provider SPI、Service、Agent、Remote/Embedded Java SDK、共享 WebUI 与 Tauri Desktop 组成的新架构。个人可选 Full 一键启动独立便携后端；Lite 连接已有本机或远程 HTTPS Service。团队可自建持续运行的 Service 或 HA 与 Agent。

![Next 1.8.0 WebUI 总览：合成运行趋势和最近任务](next/docs/screenshots/1.8.0/overview-dark.png)

### 三分钟安全体验（不需要渠道账号）

1. 安装 Full 后在本机连接中点击 **启动便携式后端**。Lite 需连接现有本机 Service 或在「设置 → 连接与身份」添加可信远程 HTTPS Service。等待「Service 已连接」。
2. 在总览展开 **三分钟安全演练**，选择系统告警或订单通知，预览内置模板和两条合成受众，再点击「创建示例并仅演练」。固定目标为保留的 `example.invalid`，不需要短信、邮件或第三方推送凭据，不创建调度、不连接供应商。
3. 打开「运行中心」核对 Dry Run 结果；模拟成功不代表渠道已受理或终端送达。正式业务请另行创建独立账号、模板、受众，并明确确认实际发送。

[图文快速上手](next/docs/quickstart-3min.md) · [完整用户指南](next/docs/user-guide.md) · [桌面连接指南](next/docs/desktop-connections.md)

### 核心能力

- **配置工作流：**六步推送向导、动态 Provider Schema、CSV/Excel 和变量预览、会话内草稿与权限隔离；新调度默认停用并明确时区。
- **运行中心：**持久化运行和明细、暂停/恢复/取消、SSE 事件序号续传、终态停止重连、回执核对及脱敏导出。只重发明确失败或未发送项；UNKNOWN 先核验，不在此重发。旧服务兼容情形下，Dry Run 从任务重新发起，不能误触发正式发送。
- **自建与集成：**Standalone、独立 Service/Agent、OpenAPI、Remote/Embedded Java SDK、按源隔离的本机/远程 HTTPS 连接及 Workspace 角色。
- **轻量桌面：**Tauri 2 + Rust + 系统 WebView；Full/Lite 同版型签名更新，默认自动检查与静默下载，安装须用户确认；不自动升级或停止独立的远程 Service。旧 Electron 壳首次转换必须[手动迁移](next/docs/tauri-migration.md)。

1.8.0 的正式发行包含 **100,000 条持久化合成 Dry Run** 本机验收（零真实发送）、16/16 候选 CI 通过和 30 项发布附件。真实厂商送达、物理设备休眠以及 1h/24h 长稳验证仍需要相应环境的独立证据。详见[本版发行与验收记录](next/docs/releases/1.8.0.md)。

<details>
<summary>Next 1.8.0 更多界面：向导与运行明细</summary>

![Next 1.8.0 六步推送向导，使用合成渠道列表](next/docs/screenshots/1.8.0/wizard-dark.png)
![Next 1.8.0 模拟测试结果，区分受理与送达](next/docs/screenshots/1.8.0/run-results-dark.png)

</details>

以上为精确 Next 1.8.0 WebUI 的浏览器截图，使用合成 API 响应，不包含真实账号或收件人；桌面与 Web 复用此 UI。[截图来源与复现说明](docs/readme-screenshots.md)。

团队使用 Docker Compose 或 Kubernetes，当前公开 OCI 镜像为 `ghcr.io/rememberber/wepush-next-service:1.8.0` 与 `ghcr.io/rememberber/wepush-next-agent:1.8.0`（Linux amd64/arm64）。独立部署、认证、备份与升级见[部署与运维](next/docs/deployment-and-operations.md)。Linux ARM/Intel macOS 暂无官方 Next 原生桌面发行，可使用可达的 WebUI 或兼容 Java 25 的精简服务包。

## AI 助手接入

两条独立的 MCP / Skill 均可通过软件界面安装 Codex，不共享登录凭据。

| 版本 | 接入入口 | 工具名称 |
| --- | --- | --- |
| Classic | 应用 → AI 助手接入 | `wepush-classic` |
| Next | 设置 → AI 助手接入 | `wepush` |

在入口点击「一键接入 Codex」，重新连接 MCP，必要时重启 Codex；也可仅安装 Skill，或导出通用 stdio MCP 配置。

Classic 使用已保存、合规的手动固定线程任务（线程 1～100，关闭结果邮件提醒），保持 Classic 运行；Next 保持 Service 可达，Tauri 安装器需 Node.js 24+。Next WebUI 也可下载 `wepush-ai.mjs`，启用认证时在客户端环境中设置 `WEPUSH_API_TOKEN`，遵守当前 Workspace 权限。

可先让助手查询任务并模拟测试。正式发送必须明确授权并核对内容与人群；提交超时先查询原运行，复用原请求编号，不盲目重发。

[Classic 接入指南](docs/classic-ai-integration.md) · [Next 接入指南](next/docs/ai-integration.md)

## 开发、帮助与历史

- **Classic：**本仓库根目录，Java 25 / Swing / FlatLaf / SQLite / MyBatis / OkHttp，使用 Maven 构建。[依赖说明](docs/classic-dependency-upgrade.md) · [构建和发布](RELEASE_CONVENTIONS.md) · [历史构建 wiki](https://gitee.com/zhoubochina/WePush/wikis/build)。
- **Next：**[`next/`](next/README.md)，Java 25、Rust/Tauri、React/Vite/TypeScript 与 pnpm。[架构及详细设计](next/docs/architecture-and-high-level-design.md) · [开发和部署说明](next/README.md) · [变更记录](next/CHANGELOG.md) · [历史发行说明](next/docs/releases/)。（1.6.0 是候选，P3 能力随 1.7.0 首次稳定发行。）
- **Classic HTTP 性能对照：**默认 HTTP/2 + HTTP/1.1 自动协商，结束日志记录协议命中、连接复用、429 及 p50/p95/p99。可用 `java -Dwepush.http.protocol=http1 -jar WePush.jar` 强制对照；`-Dwepush.http.maxConcurrency.<msgType>=20` 可按消息类型覆盖全局并发上限。
- **帮助与问题反馈：**[Classic 使用指南](docs/classic-product-guide.md) · [历史帮助 wiki](https://gitee.com/zhoubochina/WePush/wikis/help) · [GitHub Issues](https://github.com/rememberber/WePush/issues)。安全问题按[安全策略](next/SECURITY.md)私下报告。分享截图、日志或诊断前先移除凭据及真实业务数据。
- **许可：**[MIT License](LICENSE.txt)。Next 第三方组件说明见 [Third-party notices](next/THIRD-PARTY-NOTICES.md)。

<details>
<summary>早期开发过程中的麻烦与挑战（历史记录）</summary>

- Swing界面不好控制，导致需要投入较多精力和耐心
- 工作过于饱和，经常到半夜很晚才挤出一点时间
- 要做的事情有很多，比如WePush中间件及其附属的集消息中心、通知报警、任务、批量、重试、统计等于一身的方便部署的Web管理应用
- 陪家人时间变少或无
- 锻炼身体时间变少或无
- 越来越发现需要不断学习源码和底层的重要性

</details>

### 特别感谢

[WxJava](https://gitee.com/binary/weixin-java-tools) · [Hutool](https://hutool.cn/) · [FlatLaf](https://www.formdev.com/flatlaf/)

QQ 交流群：

<img alt="WePush QQ 交流群" src="screen_shoot/wepush-qq-group.png" height="200">

### 鼓励与赞赏

**如果 WePush 对您有所帮助或便利，欢迎对我每天下班和周末时光的努力进行肯定，您的赞赏将会给我带来更多动力。**

<img alt="WePush 赞赏" src="screen_shoot/wx-zanshang.jpg">
