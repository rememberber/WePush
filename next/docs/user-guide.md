# WePush Next 对外使用指南

WePush Next 是由用户自行下载、安装、部署和运维的开源产品，不依赖官方公共 SaaS、账号注册、计费订阅或云 KMS/Secret Manager。数据、密钥和运行环境均由用户掌控；完整定位和后续计划见[《产品目标、边界与路线图》](product-scope-and-roadmap.md)。

本文面向第一次下载和使用 WePush Next 的用户，适用于 `1.8.0` 稳定自部署版。

> `1.8.0` 提供明确的 1.x API、配置、数据库和 Agent 协议兼容承诺。Desktop 与发行包未使用商业代码签名；请只从项目 GitHub Release 下载，并在运行前按[发行安全指南](release-security.md)验证固定公钥签名及清单，再核对 SHA-256。详见[《兼容性策略》](compatibility-policy.md)和 [`UNSIGNED-NOTICE.md`](../UNSIGNED-NOTICE.md)。

## 1. 先选择需要的组件

WePush Next 由多个可以独立使用的组件组成：

| 组件 | 用途 | 第一次体验是否需要 |
| --- | --- | --- |
| Service | 保存配置和运行数据，提供 WebUI、OpenAPI 与 Service API，并可在本机执行任务 | 必需 |
| WebUI | 浏览器中的可视化配置、运行中心、动态 API 文档 | 已包含在 Service 发行包中 |
| Desktop UI | Tauri 桌面管理界面，Full 内置便携式 Service 和 Java Runtime，Lite 连接已安装或单独解压后端（见 [迁移指南](tauri-migration.md)） | 个人电脑推荐 |
| Agent | 从 Service 接收任务并在独立节点执行，适合远程或分布式部署 | 本地体验不需要 |
| Remote Java SDK | 供其他 Java 应用通过 Service API 集成 WePush | 按需，`1.8.0` 附件已包含 |
| Embedded Java SDK | 在 Java 应用进程内直接装配 Engine 和 Provider，不需要 Service | 按需，`1.8.0` 附件已包含 |
| Core / Engine | Service 与 Agent 内部的执行引擎 | 不需要单独安装 |

发行包的统一脚本负责安装 Standalone Service；Desktop Full 随包提供便携式 Service 与 Java Runtime（独立子进程）；Lite 不含后端，可连接已有本机或远程 HTTPS Service。

Classic 与 Next 是彼此独立的两条产品线。Classic 继续提供成熟的桌面批量推送能力；Next 当前有 14 个内置 Provider（HTTP、SMTP Email、飞书/钉钉/企微机器人、阿里云/金山云/腾讯云/华为云短信、微信公众号、小程序、企业微信应用、极光短信和极光推送）以及 4 个可选运营商签名插件。两者可以并行安装和使用，不自动共享数据；需要转移旧资源时使用 Classic 迁移助手，并先备份来源。

## 2. 下载与系统要求

官方下载页：

- [WePush Next `1.8.0` Stable](https://github.com/rememberber/WePush/releases/tag/next-v1.8.0)

发行附件：

| 文件 | 内容或平台 |
| --- | --- |
| `wepush-next-1.8.0-linux-<arch>.tar.gz` | Linux 完整包，内含 Java Runtime，推荐首次安装 |
| `wepush-next-1.8.0-macos-<arch>.zip` | macOS 完整包，内含 Java Runtime，推荐首次安装 |
| `wepush-next-1.8.0-windows-<arch>.zip` | Windows 完整包，内含 Java Runtime 和离线 WinSW |
| `wepush-next-1.8.0.tar.gz` / `.zip` | 使用系统 Java 25+ 的精简便携包；内容不含 Java Runtime |
| `wepush-next-desktop-tauri-1.8.0-<os>-<arch>.*` | 对应平台的 Desktop Full（内置便携式 Service 与 Java Runtime） |
| `wepush-next-desktop-tauri-lite-1.8.0-<os>-<arch>.*` | 纯桌面客户端，连接独立后端 |
| `wepush-next-java-sdk-1.8.0.zip` | Remote Java SDK、Embedded Java SDK 及其 POM/JAR 依赖闭包 |
| `wepush-provider-{cmpp,smgp,sgip,smpp}-1.8.0.zip` | 可选运营商短信 Agent 签名插件；各自附带 `.sha256` |
| `wepush-provider-trusted-key-1.8.0.env` | 官方插件签名 Key ID/公钥的 Agent 环境配置；附带 `.sha256` 并列入统一 `SHA256SUMS` |
| `release-metadata.json` 与 `release-metadata.json.sig` | 绑定标签、Git 提交和清单的 Ed25519 签名元数据 |
| `SHA256SUMS` | 已绑定签名的发行附件摘要清单 |
| `wepush-next-1.8.0-sbom.cdx.json` | CycloneDX SBOM |

完整包运行 Service/Agent 不要求预装 Java。精简包、从源码构建和任一种 Java SDK 需要 Java 25 或更高版本：

```bash
java -version
```

1.8.0 原生完整服务包及 Desktop 资产为 macOS arm64、Windows x64、Linux x64；暂无 macOS Intel 和 Linux ARM64 原生桌面发行。Service/Agent OCI 镜像提供 Linux amd64/arm64；精简包可在兼容的 Java 25+ 环境自部署。

### 校验下载文件

从[同一官方 Release](https://github.com/rememberber/WePush/releases/tag/next-v1.8.0)下载 `release-metadata.json`、`release-metadata.json.sig`、`SHA256SUMS` 和目标安装包。先按[发行安全指南](release-security.md#验证与升级)使用独立可信源码中的固定 Ed25519 公钥验证签名及清单；仅有同源 SHA-256 无法证明发布者身份。验签通过后计算目标文件的 SHA-256，并与其中同名行比较：

Linux：

```bash
sha256sum wepush-next-1.8.0.tar.gz
grep 'wepush-next-1.8.0.tar.gz$' SHA256SUMS
```

macOS：

```bash
shasum -a 256 wepush-next-1.8.0.tar.gz
grep 'wepush-next-1.8.0.tar.gz$' SHA256SUMS
```

Windows PowerShell：

```powershell
Get-FileHash .\wepush-next-1.8.0.zip -Algorithm SHA256
Select-String -Path .\SHA256SUMS -Pattern 'wepush-next-1.8.0.zip$'
```

两个值必须完全一致。Desktop 包也使用相同方法校验。

## 3. 五分钟安装：Standalone

Standalone 默认只监听 `127.0.0.1:18990`，使用 SQLite、本地 Artifact Store 和内嵌 Engine，不需要 PostgreSQL、对象存储或 Agent。

下载当前操作系统的完整包并解压。统一入口默认只安装 Standalone Service；安装末尾会验证 Readiness、数据库迁移版本和不会访问网络的 Provider Dry Run。

### Linux

```bash
tar -xzf wepush-next-1.8.0-linux-x64.tar.gz
cd wepush-next-1.8.0
sudo ./install/install.sh
```

### macOS

```bash
ditto -x -k wepush-next-1.8.0-macos-arm64.zip .
cd wepush-next-1.8.0
sudo ./install/install.sh
```

### Windows PowerShell

```powershell
Expand-Archive .\wepush-next-1.8.0-windows-x64.zip .\wepush-next
Set-Location .\wepush-next\wepush-next-1.8.0
Set-ExecutionPolicy -Scope Process Bypass
& .\install\install.ps1
```

安装完成后打开：

- WebUI：`http://127.0.0.1:18990/`
- 健康检查：`http://127.0.0.1:18990/actuator/health/readiness`
- OpenAPI：`http://127.0.0.1:18990/openapi.yaml`

也可以在另一个终端验证：

```bash
curl --fail http://127.0.0.1:18990/actuator/health/readiness
curl --fail http://127.0.0.1:18990/api/v1/system/info
```

需要便携运行而不安装系统服务时，Linux/macOS 在解压目录执行 `./bin/wepush-service`；Windows 执行 `install\windows\run-service.ps1`。便携模式应从解压目录启动，使默认 `.local` 数据与该目录保持在一起。完整包优先使用内含 Runtime，精简包自动使用系统 Java。

## 4. 可选：使用 Desktop UI

个人电脑无需先安装系统 Service（Full 自带后端）。首次从 Electron 迁移、Linux WebKitGTK 4.1 或 Windows WebView2 依赖请参见 [Tauri 迁移指南](tauri-migration.md)。下载、校验并解压对应平台的 Desktop 附件：

- Linux：运行 `wepush-next-desktop-tauri-1.8.0-linux-x64/WePush Next/wepush-next-tauri`。
- macOS Apple Silicon：推荐下载与校验 `wepush-next-desktop-tauri-1.8.0-macos-arm64.dmg`（Lite 对应 `-lite-`），打开后将 `WePush Next.app` 拖入 Applications，推出磁盘映像并从应用程序启动；也可使用同版型 ZIP 手动解压。应用内自动更新继续使用签名 ZIP。
- Windows：运行 `wepush-next-desktop-tauri-1.8.0-windows-x64\WePush Next\wepush-next-tauri.exe`。

Full 打开 Desktop 后，在首页点击 **启动便携式后端**，等待 Service 已连接，再创建账号、消息和受众。便携后端只监听本机，数据保存在 Desktop 用户数据目录的 portable-service 子目录，退出 Desktop 会通过私有子进程控制通道优雅停止其管理的后端（不会停止外部 Service）；不需要管理员权限。Windows 手动选择后端的用户须使用 1.3.2 或更新的官方包，以支持安全关停。如果已安装系统 Service，Desktop 优先连接该服务。需要关掉 Desktop 后持续调度的用户，按上一节的系统服务安装流程操作。设置 → 本机 WePush Next Service 中，便携式与系统服务各有独立的启停按钮和状态（启动中、运行中、停止中、已停止；系统服务未安装时提供安装指引）。便携后端启动后，同一按钮切换为 **停止便携式后端**；停止前需确认，安全关停后数据保留。macOS 关闭窗口不等于退出应用，可使用 Command-Q 退出。设置页也可读取日志和生成诊断。

Lite 不内置后端；可选择已有本机 Service 或添加远程 HTTPS Service。详见[桌面连接指南](desktop-connections.md)。

Tauri Desktop 的 API Token 按连接源通过系统 Keyring 写入操作系统原生安全存储；如果 Linux 桌面没有可用 Keyring，Desktop 会拒绝以弱后端持久化。浏览器 WebUI 默认只写 `sessionStorage`，关闭标签页后即清除，不再使用长期 `localStorage`。

由于发行包没有商业签名，macOS Gatekeeper 或 Windows SmartScreen 可能显示未知开发者/发布者。只有在文件来自项目正式 Release、固定公钥签名和 SHA-256 校验均通过时，才使用系统提供的“打开”流程；不要全局关闭系统安全能力。

不想安装 Desktop 时，可以安装或手动启动独立 Service 并使用浏览器 WebUI；如连接同一 Service，两种 UI 共享数据。便携式 Desktop 和系统 Service 默认使用独立数据目录。

### 4.1 `1.8.0` 设置与主题

- 顶部主题选择支持亮色、暗色和跟随系统；选择保存在本地浏览器偏好中，不会上传。
- 系统管理员可在设置页为当前 Workspace 设置 Agent、活动 Run、总发送并发、Artifact 容量和默认保留期。降低上限不会自动删除资源；超过新上限时，新增操作会给出可诊断拒绝。
- “生成诊断包”会由 Service 返回结构化脱敏 ZIP；仍应把它视为内部运维资料，不要公开上传。
- 1.3.3 起旧 Electron Desktop 提供自动检查与后台下载设置；旧 Electron 首次升级当前 Tauri 必须手动安装并离线迁移，不支持跨壳自动更新。自 1.7.4 起 Tauri Full/Lite 默认开启每日检查与静默下载，已关闭设置继续生效，随时可在设置中关闭；下载会校验发行签名和 SHA-256，安装须用户确认，先安全关停便携后端，保留旧程序备份并在启动失败时恢复。不发送遥测。
- Web 也可显式启用每日 Service 版本检查，不会自动重启或修改远程 Service。独立服务器继续使用管理员升级脚本。
- macOS Desktop 可拖动顶部标题、空白及侧栏品牌区；搜索、主题和导航按钮可正常点击。
- Account 的认证熔断面板显示跨 Run 认证失败和冷却状态。先修正 Secret/凭据，再由管理员复位；网络失败、限流或 Recipient 错误不会计入认证熔断。
- 运营商短信使用 Release 中独立的 CMPP/SMGP/SGIP/SMPP 签名插件。安装前校验 `SHA256SUMS` 并配置发行公钥；这些插件当前处理主动提交和长短信，不处理状态报告或上行短信。
- **设置 → AI 助手接入** 可安装 Codex MCP 与 Skill，或下载 `wepush-ai.mjs`。正式发送仍需预览确认。说明见[《AI 助手接入指南》](ai-integration.md)。

### 4.2 数据与身份管理

- Desktop 设置中的便携后端管理提供打开数据目录、日志、登录启动偏好、离线备份/恢复、已有官方系统备份迁移及手动后端升级。执行恢复或迁移前应停止源和目标，保留完整备份，不会自动修改正在运行的系统 Service。
- 在系统导航中选择 **Classic 迁移**，只选择已关闭 Classic 后复制的数据库。核对目标地址与工作区，先预览并保留原始备份；不支持或同名项明确跳过，导入账号须手动核对/启用，不触发发送。完整范围见[《Classic 迁移指南》](classic-migration.md)。
- 设置中的 **Workspace 管理** 提供创建、切换与重命名，**API Tokens** 中选择角色和有效期、保存仅一次出现的明文，再按需撤销。系统管理员可创建工作区；有权限的工作区管理员可维护名称和令牌。撤销当前令牌后需要重新认证；详见[《Workspace 与 API Token 管理》](workspace-and-token-management.md)。

## 5. 完成第一次安全 Dry Run

### 新建推送（推荐首次使用）

从工作台点击 **新建推送**，按六步完成：选择支持 Dry Run 的渠道、配置或复用账号、编辑或复用消息、添加受众、运行模拟测试、核对正式发送确认。模拟测试不发送真实消息；全部模拟通过、资源未变更且确认有效才可勾选正式发送。实际连接测试是独立、可选操作；正式发送可能发生实际费用。支持直接粘贴最多 5,000 条受众，多列以 Tab 分隔；大文件在高级模式导入。已保存的资源在高级模式仍可编辑；退出向导不会删除它们。若提交中断，先到运行中心核对，不盲目重发。

### 高级模式

以下步骤保留原有独立资源管理入口，可按需单独配置与调度。

下面的流程只验证 Account → Message → Audience → Job → Engine → Provider 全链路。HTTP Provider 的 Dry Run 不会向配置的远端地址发送 HTTP 请求。

### 5.1 创建 HTTP 账号

1. 打开 `Providers`。
2. 选择内置的 `HTTP` Provider。
3. 账号名称填写 `Preview HTTP`。
4. `baseUrl` 填写 `https://example.com`。
5. `connectTimeout` 保持 `PT5S`。
6. `allowPrivateAddresses` 保持关闭，`auth` 保持 `NONE` 或不配置。
7. 点击“保存账号”。

需要渠道凭据时，管理员可展开 **密钥准备 / Secret**，先查询 namespace/name/version，再录入密钥并确认；仅显示配置状态，表单和消息不保存密钥明文。

只有明确受信的内部 HTTP 服务才应启用 `allowPrivateAddresses`。默认关闭可避免任务访问本机、局域网和云元数据地址。

### 5.2 创建消息

进入“消息”，选择 HTTP Provider，并填写：

- 名称：`Preview message`
- 方法：`POST`
- 路径：`/messages`
- Headers：`{"Content-Type":"application/json"}`
- Body Template：

```json
{
  "name": "{{name}}",
  "mobile": "{{mobile}}"
}
```

模板变量使用 `{{fieldName}}`，运行时从每个 Recipient 的 `fields` 中取值。保存消息后会形成不可变修订。

### 5.3 创建受众

进入“受众”，新建 UTF-8 CSV 文件：

```csv
itemId,mobile,name
alice,13000000000,Alice
bob,13100000000,Bob
```

1. 填写受众名称，选择 Excel `.xlsx`（选择工作表，公式须先转为值）、CSV、TSV、TXT，或粘贴名单/表格。支持 UTF-8、GB18030（含 GBK/GB2312）和 UTF-16；每份文件及转换输出不超过 24 MiB。Excel 上限 100,000 数据行、256 列和 500,000 单元格。TXT 每行同时是受众 ID 和可映射字段。号码或长 ID 在 Excel 内请预先设为文本以避免精度丢失。
2. 选择 `itemId` 列，把 `mobile`、`name` 映射到同名 Recipient 字段。
3. 点击“上传并预览”，核对总行数、接受数、错误数和重复数。
4. 有错误时先下载错误行 CSV；重复 `itemId` 只保留首次出现的记录。
5. 点击“确认并生成 Snapshot”。

`itemId` 应在同一受众中保持稳定且唯一；字段必须覆盖消息模板引用的变量。更新已有受众时请选择目标受众，提交后会生成新的不可变 Snapshot，不会改变既有 Run。

### 5.4 创建任务并运行

1. 进入“任务与调度”。
2. 选择刚创建的账号、消息和受众。
3. 保持较小的目标并发，例如 `2`。
4. 保存任务。
5. 在右侧任务卡片点击 `Dry Run`。
6. 进入“运行中心”，查看状态、计数、事件和每条 Recipient 的结果。

正常情况下，两条结果会以 Provider Code `DRY_RUN` 成功完成。该过程不会请求 `example.com/messages`。

## 6. 正式 HTTP 发送

完成 Dry Run 后，在任务卡片点击“正式发送”。界面会先展示 Provider/版本、账号、受众及数量、完整策略、目标并发、限速和预计执行规模。只有再次点击“我已核对，开始发送”才会创建真实 Run；确认令牌五分钟有效，并绑定当前资源版本，资源变化后必须重新核对。

> 将 `dryRun` 设为 `false` 会真实访问 HTTP 目标。请先使用专用测试端点、小范围受众和服务端幂等机制验证，不要把上面的 `example.com` 示例用于正式运行。

运行结束后进入「运行中心」。终态正式 Run 的明确 FAILED 或 UNSENT 项可点击「重发失败或未发送项」，预览匹配数量，经明确确认后创建带来源 Run ID 的新 Run，沿用来源 Run 冻结的 Snapshot。UNKNOWN 先核对已支持的渠道回执或人工对账，1.8.0 界面不提供直接重发入口。Dry Run 从任务重新发起模拟测试，以免旧 Service 的重试触发正式投递。提交响应不明时先核对运行记录，使用原预览和原幂等请求编号，不重新创建预览盲目重发。

直接调用 API 时同样必须先获取确认上下文：

```bash
curl --request POST \
  http://127.0.0.1:18990/api/v1/workspaces/ws_default/jobs/<JOB_ID>/run-confirmation

curl --request POST \
  --header 'Content-Type: application/json' \
  --header 'Idempotency-Key: replace-with-a-unique-value' \
  --data '{"dryRun":false,"policyOverrides":{},"reason":"manual-live-run","confirmationToken":"<TOKEN_FROM_PREVIOUS_RESPONSE>"}' \
  http://127.0.0.1:18990/api/v1/workspaces/ws_default/jobs/<JOB_ID>/runs
```

开启 API Security 后还需添加：

```text
Authorization: Bearer <TOKEN>
```

HTTP Provider 不跟随重定向，默认阻止私有地址，限制响应体大小，并支持配置成功状态码与幂等 Header。正式接入前应按目标系统的认证、限流、超时和幂等约定完成配置。

SMTP、机器人、短信、微信系渠道与极光推送使用相同的 Account → Message → Audience → Job → Dry Run → 正式确认流程。每个渠道的最小 Account、Message、Recipient、SecretRef、连接测试边界、限流和 Provider Code 处理见[《内置 Provider 指南》](provider-guide.md)。所有正式发送都使用用户自己的渠道账号与额度，WePush 不提供集中账号、代充值或平台代理发送。内置渠道与 Classic 消息类型/迁移边界详见[渠道兼容矩阵](classic-next-channel-matrix.md)；渠道受理不等于真实送达，UNKNOWN 不自动重发，详见[生产可靠性](production-reliability.md)。

## 7. API 文档与 Java SDKs

当前源码还提供 **设置 → AI 助手接入**，可一键安装 Codex MCP + Skill 或导出其他客户端的 MCP 配置。完整步骤见[《AI 助手接入指南》](ai-integration.md)，需要使用包含此功能的新构建。

WebUI 的“API 文档”会读取 Service 提供的 OpenAPI，支持查看请求 Schema、生成请求和动态调试。写操作发送前会二次确认；权限、审计和同源限制仍由 Service 强制执行。

Remote Java SDK 是 Service API 客户端，不依赖 Core、Engine 或具体 Provider。当前发行包和独立 SDK 压缩包都包含它，安装说明见 [Java SDK README](../sdk/README.md)。

最小示例：

```java
try (var client = WePushClient.builder()
        .endpoint(URI.create("http://127.0.0.1:18990"))
        .build()) {
    var system = client.system().info();
    var providers = client.providers().list();
    var workspace = client.workspace("ws_default");
    var runs = workspace.runs();
}
```

Embedded Java SDK 依赖 Core Engine，但不依赖 Service、Agent、数据库或 Spring；应用显式注册允许的 Provider，并直接传入执行快照和 Recipient：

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

`beta.1` 发行包和独立 Java SDK 附件同时包含 Embedded SDK 与所需依赖。完整依赖、配置、资源所有权和示例见 [Embedded Java SDK README](../sdk/embedded-java/README.md)。

## 8. 何时需要 Agent

默认内嵌执行模式下，Service 自己调用 Core Engine，本地体验不需要 Agent。以下情况再部署 Agent：

- 任务需要在另一台主机或受控网络中执行。
- 希望 Service 只承担控制面，执行资源独立扩缩容。
- 不同执行节点需要安装不同 Provider 插件。
- 需要借助 Lease、Fencing、心跳和远端 Artifact 回传管理分布式运行。

Agent 使用 Service 的 `19090` gRPC 控制流。跨主机部署必须使用 Enrollment、长期 Credential 和 TLS/mTLS，不应沿用回环开发的明文配置。完整步骤见[部署与运维文档](deployment-and-operations.md)。

## 9. 安装为系统服务

统一 `install/install.sh` 或 `install/install.ps1` 默认安装 Standalone Service。高级部署可直接调用平台目录下的安装器并传入 `service`、`agent` 或 `all`。

### Linux / systemd

```bash
tar -xzf wepush-next-1.8.0-linux-x64.tar.gz
sudo ./wepush-next-1.8.0/install/install.sh
systemctl status wepush-next-service
```

### macOS / launchd

从普通登录用户的终端使用 `sudo`，安装器会将该用户作为非 root 服务用户：

```bash
ditto -x -k wepush-next-1.8.0-macos-arm64.zip .
sudo ./wepush-next-1.8.0/install/install.sh
launchctl print system/com.fangxuele.wepush-next.service
```

无人值守安装需要显式设置已经存在的 `WEPUSH_SERVICE_USER`。

### Windows Service

以管理员 PowerShell 执行：

```powershell
Expand-Archive .\wepush-next-1.8.0-windows-x64.zip .\release
Set-ExecutionPolicy -Scope Process Bypass
& .\release\wepush-next-1.8.0\install\install.ps1
Get-Service WePushNextService
```

Windows 发行包已经携带并再次校验固定版本 WinSW；安装阶段不访问网络。精简包也携带 WinSW，只有 Java 由系统提供。

配置路径、备份、升级、卸载、Server/HA、PostgreSQL、S3 与插件步骤见[部署与运维文档](deployment-and-operations.md)。

## 10. 数据、备份与安全

便携 Standalone 默认保存：

- SQLite：`.local/data/wepush-next.db`
- Secret 主密钥：`.local/secrets/master-key.json`
- Artifact：`.local/artifacts`

系统服务安装后的路径因操作系统而异，具体以部署文档和生成的 `service.env` 为准。正式 `backup` 会停止相关服务，写入格式/版本/内容清单和每个文件的 SHA-256，再调用 Restore 校验；`restore` 会先保留恢复前副本，替换后执行安装健康门，失败则自动恢复原数据。数据库、Secret 主密钥、Artifact、Agent Identity、Journal、Event/Completion Outbox 和插件必须作为一个一致备份恢复。

默认无认证模式仅允许 Service 监听回环地址。不要直接把 `127.0.0.1` 改成 `0.0.0.0`。非回环监听必须同时启用 API Security、设置强 Bootstrap Token，并在网络入口配置 TLS；Server 模式还会强制 PostgreSQL、S3-compatible Artifact Store 和 Agent gRPC TLS。

## 11. 常见问题

### UI 显示 Service 未连接

- 确认 `http://127.0.0.1:18990/actuator/health/readiness` 可访问。
- 使用系统 Java 时确认版本为 25 或更高。
- 检查 `18990` 是否被其他程序占用。
- Tauri 1.8.0 支持本机 `127.0.0.1:18990` 或设置中的远程 HTTPS Service；详见[桌面连接指南](desktop-connections.md)。

### Service 启动后看不到 WebUI

- 使用发行包中的 `bin/wepush-service`，或按 Windows 便携命令设置 `WEPUSH_WEB_ROOT`。
- 确认解压目录下存在 `web/index.html`。
- 直接从源码 JAR 启动时需要先构建 WebUI，或单独设置静态资源目录。

### HTTP 运行报告 `SSRF_BLOCKED`

目标解析到了私有、回环或受限地址。只有目标确实是受信内部服务时，才在 Account 中开启 `allowPrivateAddresses`；不要为了绕过未知错误而开启。

### API 返回 `401` 或 `403`

Service 已开启安全模式。把 Bootstrap Token 或已签发 Token 填入 WebUI“设置 → 当前 API Token”；命令行请求使用 `Authorization: Bearer <TOKEN>`。

### 操作系统阻止 Desktop 首次启动

先核对来源和 SHA-256。校验不一致时立即删除文件；校验一致时使用操作系统针对单个应用提供的确认流程，不要关闭 Gatekeeper、SmartScreen 或终端安全软件。

## 12. 反馈与进一步文档

- [Next README](../README.md)
- [产品目标、边界与路线图](product-scope-and-roadmap.md)
- [内置 Provider 指南](provider-guide.md)
- [AI 助手接入指南](ai-integration.md)
- [架构与概要设计](architecture-and-high-level-design.md)
- [详细设计](detailed-design.md)
- [部署与运维](deployment-and-operations.md)
- [实现状态](implementation-status.md)
- [本版本 Release Notes](releases/1.8.0.md)
- [安全策略](../SECURITY.md)

普通问题和功能建议可提交 GitHub Issue。安全漏洞不要公开披露，请按 `SECURITY.md` 中的方式私下报告。

### Tauri 迁移与版型

新版 Full 自带 Java 和便携后端，Lite 可连接本机 Service 或选取独立后端包。Tauri 使用系统 WebView 和操作系统 Keyring，旧版 Token 不自动复制。首次请先离线备份并手动恢复；详见 [迁移指南](tauri-migration.md)。


### 1.8.0：Tauri 多连接与工作流

- 设置 → 连接与身份 → 选择本机便携后端（默认），或添加远程 Service 的 HTTPS 源地址（不包含路径、用户名、密码、查询参数）。先测试连接并检查 Service 版本、Workspace 与角色，再切换；凭证按连接源独立保存，远程地址须使用 WebPKI 信任的有效 HTTPS 证书（不接受自签名或私有 CA）。不建议将 Service 裸露公网，应使用可信 HTTPS 反向代理或专网。
- Full 可以管理本机便携后端；Lite 不内置 Java。远程连接不会启动、停止、升级或恢复独立 Service。桌面签名更新仍是应用自身的更新；独立远程 Service 由管理员升级。
- 只读身份和断线期间不会显示或允许发送写入。任务中心加载更多保留分页，终态事件流停止重连。
- 向导中的草稿只在当前已验证身份、连接和 Workspace 的会话内保存；离开页面可返回，切换身份/工作区前需确认丢弃。不会将收件人或凭证写入 Web Storage。新调度默认停用并跳过错过的时段，核对时区和下次执行后才启用。
- 旧 Service 的 Dry Run 重试可能进入发送流程，新界面不提供这类重试入口；从任务明确重新发起 Dry Run。未知项先对账，不自动重发。
