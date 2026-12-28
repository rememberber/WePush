# WePush Next 1.7.0 Tauri 迁移与验收

1.7.0 是首个 Tauri Desktop 发行版本。Tauri 2/Rust 仅替换 Desktop 外壳，UI 保留 React，业务 Service/Agent 继续使用 Java 25。Classic 和原来的 Electron 源码保持独立。

## 如何选择

| 版型 | 功能 | 发行文件 |
| --- | --- | --- |
| Full | 内置 Java 25 与便携后端；可连接已运行的本地或远程 HTTPS Service | `wepush-next-desktop-tauri-1.8.0-<os>-<arch>` |
| Lite | 不包含 Java 与 Service；连接已运行的本地或远程 HTTPS Service，或选取另行解压的官方后端 | `wepush-next-desktop-tauri-lite-1.8.0-<os>-<arch>` |

发行包含 macOS arm64 ZIP、Windows x64 ZIP 和 Linux x64 TAR.GZ。自 1.7.2 起，macOS Apple Silicon 另外提供 Full/Lite DMG（推荐首次手动安装）：校验发行签名和文件 SHA-256，双击 DMG，将其中 **WePush Next.app** 拖到 **Applications**，推出镜像后从应用程序启动。ZIP 保留用于原生签名自动更新，也可手动解压安装。DMG 是安装载体，不等于 Apple 开发者签名或公证；未公证的 App 仍遵循系统安全提示，不需要关闭 Gatekeeper。Windows 需系统 WebView2 Runtime，Linux 需 WebKitGTK 4.1（例如 Ubuntu 的 `libwebkit2gtk-4.1-0`）与 GTK 3；macOS 使用系统 WKWebView。Full 不另装 Java，Lite 选择精简后端时需要本机 Java 25+。两版只有安装 AI MCP/Skill 时才需要 Node.js 24+，一般发送业务不依赖 Node。

## 从 Electron 迁移

1. 在旧 Electron 客户端停止其便携后端，进入设置的便携数据维护，生成完整校验备份。备份包含主密钥与业务数据，仅存放在可信私有目录。不要复制正在运行的数据库，也不要导入原始 profile。
2. 从同一可信 GitHub Release 下载正确系统和版型，校验固定信任锚签名、SHA256SUMS 与包摘要。macOS 推荐打开 DMG 后拖入 Applications（ZIP 也可解压移到本机可写目录）；Windows/Linux 解压完整目录，不单独移动二进制。未用商业签名/公证，系统可能显示安全提示；遵循系统提示和组织安全策略。不要关闭 SIP、Gatekeeper 或系统安全功能。
3. 先保留 Electron 应用。Tauri 的应用标识和数据目录独立（macOS 通常为 `~/Library/Application Support/com.fangxuele.wepush.next.tauri`）。打开新客户端，在设置选择恢复刚才生成的官方校验备份；旧 Electron 文件不会改动，当前 Tauri 数据如存在也会先保留恢复副本。
4. 重新输入 API Token，登录后确认 Workspace、账号、模板、任务、历史与调度。Token 不跨壳自动复制。按需重新选择启动偏好、签名更新偏好及 AI 接入。
5. 只开启一个便携后端。用模拟测试核对结果，确认无重复调度或端口冲突后，再决定是否移除原 Electron 客户端。若需回退到 1.5.0，使用原 1.5.0 数据备份，不能直接打开已经执行 V18 迁移的新版数据库。

使用远程或独立系统 Service 时，不需要迁移该 Service 的业务数据，新旧 Desktop 都不应自动升级它。由管理员单独管理其安装与升级。

## 自动更新

Tauri 原生更新模块复用已固定的官方 Ed25519 公钥，验证签名发行元数据和 SHA-256，之后才接受同版型/系统/架构的 Tauri 资产。已下载文件安装前再次核验；用户明确确认后安全停止自有便携后端，在同文件系统内保留旧程序并替换、重启。新版提前退出时恢复旧程序；如果仍运行却未确认就绪，保留旧程序备份并提示人工处理，不强行杀进程。macOS 走系统打开机制；未公证的程序可能仍受 Gatekeeper 限制。没有 Apple 开发者证书不影响 Ed25519 验签本身，但这不能代替 Apple 身份证明或公证。

旧 Electron 发行物命名不同，不能直接使用现有旧壳更新器安装 Tauri。首次必须按上节手动迁移。若新壳后续正式版本不可用或签名失败，拒绝安装；不回退到单纯 SHA 校验。

### 更新残留自动清理（1.7.1 起）

- 客户端正常加载主界面后，在后台执行清理；持续运行期间每 24 小时检查一次，不依赖自动检查新版本开关，不联网、不弹窗。更新下载、校验或安装期间跳过。
- `updates-tauri` 中只清理超过 24 小时的 UUID 命名不完整下载、偏好临时文件，以及已安装或已被更高版本替代的官方发行包。仍可安装的最新版下载包、更新偏好与最后安装结果保留。
- 仅处理与当前安装位置和 profile 对应、具有本地更新计划的同级 `.wepush-update-*` 暂存目录。更新成功后原助手仍尽力回收旧 App；若 Windows 等系统锁定文件，后续按完成记录自动重试，7 天后清理剩余已确认的旧程序、解压目录和更新助手。失败但已恢复原程序的暂存目录也可在 7 天后清理。确认超时、回滚未完成、来源无法识别或缺少明确完成凭据且仍含旧 App 的目录，保留供人工恢复。
- 不删除手动保留的 Electron/Classic 应用、任意 Downloads 或系统临时文件、数据库、密钥、Token、Artifact、便携数据备份或后端回滚目录。不会跨目录跟随符号链接、Windows junction；锁定或权限不足时留待下次，不提权、不强删。


## 开发和验收

在 `next/ui` 安装锁定依赖，准备 Rust stable、系统 WebView SDK 和 Node 24+：

```bash
pnpm install --frozen-lockfile
pnpm dev:desktop # Tauri
pnpm dev:desktop:electron # 保留的旧壳
pnpm --filter @wepush-next/desktop-tauri prepare:desktop
pnpm --filter @wepush-next/desktop-tauri test:native
# Full: WEPUSH_DESKTOP_BACKEND_ROOT=/path/to/official-extracted-backend
pnpm --filter @wepush-next/desktop-tauri package
# Lite: 不设置 WEPUSH_DESKTOP_BACKEND_ROOT
```

源代码在 `next/ui/apps/desktop-tauri`，包输出在该目录下的 `release`。原生 smoke 使用系统临时目录和固定合成受众，不访问已安装 profile 或发送真实推送；若本机端口 18990/19090 已占用，拒绝启动。Linux 通过 xvfb-run 运行。CI 中保留 Electron 回归和新增 Tauri 双版型原生验证。

本机 Apple Silicon 候选验收：Full 198 MiB（ZIP 154 MiB），Lite 13 MiB（ZIP 4.8 MiB）；原已安装 Electron 约 469 MiB。真实 WKWebView 启动 Full/Lite 均通过；Full 真实 WebView 到 Service 的 CSP/CORS/IPC 探针、内置后端 Dry Run 两条、停止释放端口、重启数据恢复、再次停止均通过。Rust 单测 21 项（含真实 Electron 离线备份导出/恢复互通）与实际 Full/Lite ZIP 原生更新器解包、身份及系统签名校验 1 项通过；UI 单测 42 项、浏览器 E2E 28 项通过，pnpm audit 无已知漏洞。Windows/Linux 原生验证由发布门禁执行，以 GitHub Actions 记录为准；跨版本 OTA 安装结果按实际测试记录确认，真实厂商送达或长稳 P3 演练需要单独记录。
