# WePush Next 升级与回滚指南

本文以 `1.7.4` 或 `1.5.x` 升级到 `1.8.0` 为主要路径，也适用于 `0.1.0-beta.1` 或 `1.0.0` 经稳定版升级和后续 `1.x` Minor/Patch 升级。完整兼容承诺见[《兼容性策略》](compatibility-policy.md)。

`1.8.0` 沿用 `1.2.0` 的 Java 25 基线，保留 1.7.0 的 V18 独立回执核验表。精简包部署与 Java SDK 使用方须先将系统 Java 升级至 25+；完整包使用随包提供的 Java 25 运行时。旧版发布说明中的 Java 21 要求仅适用于 `1.1.0` 及更早版本。

## 1.7.0 的特别注意

V18 新增核验回执表。升级前暂停发送与调度、正常停止后端，并备份完整数据库、Master Key、Artifact、Agent 元数据与插件。若从 1.7.0 回滚到 1.5.0，须恢复升级前完整备份，不能只回滚程序。1.5.0 的旧更新器尚不具备发行签名能力；首次采用新信任机制时，建议依照[发行安全](release-security.md)独立验证签名和构建来源后再手动安装。新的更新器不会对 1.7.0 及以上版本降级为仅 SHA-256 校验。

## 1.8.0 的特别注意

数据库仍为 V18，先保留完整备份；推荐回滚版本为 1.7.4。Tauri Full/Lite 增加按源隔离的本机及远程 HTTPS 连接，原生更新仍仅安装自身同版型客户端，不会停止或升级远程 Service。详见 [1.8.0 发行说明](releases/1.8.0.md)。

## 1.7.4 的特别注意

macOS Full/Lite 沿用 1.7.2 的手动安装 DMG；已有 Tauri 可以继续在设置中通过原生验证的同版型 ZIP 自动升级，无需手动重新安装。Service/Agent 仍使用原压缩包、数据库 V18 不变。详见 [1.7.4 发行说明](releases/1.7.4.md)。

## 1.7.1 的特别注意

1.7.0 Tauri Full/Lite 可以通过同版型签名更新升级到 1.7.1。服务数据沿用 V18，不新增迁移。新版仅静默清理已确认更新留下的程序暂存及过期缓存，未确认回滚的备份仍保留；详见 [1.7.1 发行说明](releases/1.7.1.md)。

## Desktop 自动检查和一键更新

旧 Electron 1.3.3 起提供更新入口，但首次转换为 Tauri 必须手动迁移。已有 Tauri 的用户，在 **设置 → 版本更新** 可独立检查 Desktop 版本，无需连接 Service。参考 Classic 与 MooTool 的交互，自 1.7.4 起 Tauri Full/Lite 默认开启自动检查和后台签名校验下载；已有明确关闭选项保持不变，设置中可随时关闭。旧 Electron 回退构建继续保留原有选择，不会自动迁移。启动后及每 24 小时检查一次，手动检查始终可用。只认 `next-vX.Y.Z` 正式稳定版，忽略 Classic、草稿、预览、同版本和降级版本。

- 当前发行组合：macOS Apple Silicon、Windows x64、Linux x64。下载本机对应平台、架构及相同 Full/Lite 版型的包，先使用固定 Ed25519 公钥验证发行签名元数据及清单，再核对 SHA-256 和文件大小，安装前再次验证。SHA-256 用于完整性验证，不替代发布者代码签名；请遵守未商业签名发行物的提示。
- 下载过程中不会退出应用；下载失败可重试。已下载包可在设置中打开位置，重新检查并下载时将复用 SHA-256 正确的缓存。
- 用户确认 **退出并自动安装** 后，先校验并解压到安装目录同级临时目录，再安全关闭 Desktop 自己启动的后端。更新助手等待旧 Desktop 退出，将旧程序搬到同级 `.wepush-next-update-*/previous` 备份，然后同文件系统替换并启动新版本。新版成功加载页面后确认启动；替换失败或新版启动前退出将恢复旧程序。如果新版仍运行但确认超时，保留备份，不强制终止程序。最后安装结果及日志位于 Desktop 的用户数据目录 `updates/` 中。
- 不修改用户数据目录（数据库、密钥、Token、Artifact）、不覆盖其他系统服务、不自动升级独立的 Service/Agent 或远程服务器。大版本涉及数据库迁移时，务必另行备份便携后端数据，再启动升级后的 Service。更新助手的程序回滚发生在新版 Desktop 启动确认之前，不会擅自回滚已迁移的数据。
- 如果当前安装目录只读、macOS App Translocation、架构不支持、磁盘空间不足或安全关停失败，保留原安装，可从设置打开已验证的下载包手动安装。不要删除备份，直到新版本及本地数据验证通过。
- Web 在设置中可单独启用自动检查连接的 Service（打开 Web 时每 24 小时），也可手动检查；仅提示版本和提供发行页，不对远程服务器实施自动停机。独立 Service/Agent 部署请在维护窗口使用下文带备份和健康检查的管理员升级脚本。

## 1. 升级前检查

1. 确认当前版本且 Installation Health 为 `UP`。已有 1.7.4 可走同版型签名升级，从旧 Electron 按下文手动迁移；更早的数据库基线先阅读[兼容性策略](compatibility-policy.md)，保留完整备份并在隔离环境验证。使用精简包或 Java SDK 时，先安装 Java 25+。
2. 确认磁盘有足够空间同时容纳当前数据、备份和新发行包；建议可用空间不低于数据目录大小的两倍加发行包大小。
3. 从 GitHub Release 下载正确平台/架构/版型的 `1.8.0` 包、签名元数据及 `SHA256SUMS`，依照[发行安全指南](release-security.md#验证与升级)先验签再核对摘要。
4. 阅读 [`UNSIGNED-NOTICE.md`](../UNSIGNED-NOTICE.md)。macOS/Windows 发行物没有商业代码签名。
5. 暂停新 Schedule 或选择业务低峰。正在运行的外部发送必须先完成或由操作员确认结果处理方式。

## 2. 自动备份与升级

升级脚本会在切换版本前创建完整备份，安装新版本后检查 Readiness、Flyway 当前版本和内置 HTTP Provider 的无网络 Dry Run。任一步失败都会恢复旧版本链接和升级前数据。

Linux：

```bash
sudo /opt/wepush-next/current/install/linux/upgrade.sh \
  wepush-next-1.8.0-linux-x64.tar.gz <sha256>
```

macOS：

```bash
sudo /Library/WePushNext/current/install/macos/upgrade.sh \
  wepush-next-1.8.0-macos-arm64.zip <sha256>
```

Windows（管理员 PowerShell）：

```powershell
& "$env:ProgramFiles\WePush Next\current\install\windows\upgrade.ps1" `
  -Archive .\wepush-next-1.8.0-windows-x64.zip `
  -ExpectedSha256 <sha256>
```

## 3. 升级后验证

- `GET /actuator/health/readiness` 返回 `UP`。
- `GET /actuator/health/installation` 显示数据库迁移和内置 Provider Dry Run 通过。
- `GET /api/v1/system/info` 返回 `1.8.0`。
- Installation Health 显示 Flyway 当前版本为 V18；`workspace_policy`、`account_auth_circuit` 和 `artifact_multipart_upload` 已创建。新增核验回执表。
- 原 Workspace、Account、Message、Audience、Job、Schedule、历史 Run 和 Artifact 可读取。
- Agent 重新连接，Provider Catalog 完整；如使用超过 1 GiB Artifact 或运营商插件，确认 Agent 也为 `1.8.0` 并已配置本版本发行签名公钥。先执行 Dry Run，再用自有测试目标执行小规模真实发送。
- 需要 AI 助手时，在 Desktop **设置 → AI 助手接入** 重新安装 MCP/Skill，或使用发行包中的 `ai/wepush-ai.mjs`。旧的 `1.1.0` 安装包没有该安装器。
- Server/HA 确认周期扫描持续工作，并在 PostgreSQL 日志/指标中检查通知链路；`LISTEN/NOTIFY` 失效不得阻断 Run、Agent 命令或 SSE 推进。
- 备份文件仍保留在默认备份目录，且可用 Restore 的 `--validate-only` / `-ValidateOnly` 验证。

## 4. 回滚

升级健康检查失败时脚本会自动回滚。升级成功后如需人工回滚，先停止 Service/Agent，再使用升级前备份恢复；不要只替换 JAR 而保留未经确认的新数据库。

`1.7.0` 新增 V18 表。从 `1.5.0` 升级时，受支持的回滚目标是 `1.5.0`；若数据库曾经过 `1.1.0` 的 V15–V17，不能把只替换 JAR 当成回滚到 `1.0.0`。无论目标版本如何，都必须通过升级前完整备份恢复。备份同时覆盖数据库、Master Key、Artifact、Agent Identity、Journal、Event/Completion Outbox 和插件。

Restore 会：

- 拒绝路径穿越、非普通文件、未列入摘要的 Payload 和内容摘要不一致；
- 在替换前保留 `pre-restore-*` 原目录；
- 恢复后运行 Installation Health；
- 健康检查失败时恢复操作前数据。

## 5. 卸载

默认卸载只删除服务注册和程序文件，保留配置与数据。只有显式使用 `--purge`（Linux/macOS）或 `-Purge`（Windows）才删除用户数据。执行 Purge 前必须自行保存需要保留的备份。

三平台默认卸载、数据保留和显式 Purge 都进入发行自动化门禁。

## 从 Electron（1.5.x）首次迁移至 Tauri（1.7.0）

这是手动迁移，而不是同一壳的原地自动升级。先停止旧客户端自带便携后端并导出校验备份；新客户端在独立目录、独立 profile 启动，选择恢复离线备份并重新认证 Token。不要让两端同时调度，不要直接覆盖旧数据目录。验证通过后再决定是否移除 Electron。详细操作和 Full/Lite 说明见 [Tauri 迁移指南](tauri-migration.md)。
