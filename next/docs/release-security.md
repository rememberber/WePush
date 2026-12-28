# 发行签名、来源证明与更新安全

## 1.7.3 起：精确提交的 CI 产物晋升

- 推送 develop（或在 develop/master 对该提交手动运行 CI）执行完整测试，保存七组产物 30 天。master 快进时只可复用同一仓库同一完整 SHA 的成功 develop CI；无法验证则完整运行。标签仅触发 Release，不重复运行普通 CI。禁止从 PR、fork、其他分支、跳过的 job 或不同提交晋升产物。
- Release 的 source job 通过 GitHub Actions API 核对 CI workflow、同仓库、提交、完整的 16 项 job 成功状态及七组未过期的唯一产物 ID、大小和 SHA-256；下载前固化这一计划，下载中校验原始 ZIP 大小和 SHA-256，严格校验归档文件名并拒绝重复、符号链接、路径穿越和空文件。最终发布的是原生 smoke 和 updater archive test 通过后的确切桌面包，不是重新编译的副本。
- 插件签名专用 job 从同一验证产物提取 Agent 验证四个签名插件，镜像 job 使用同一服务器包，两者并行；镜像版本标签可能先于最终 GitHub Release 出现。最终发布仍要求全部 job 成功、旁路及统一 SHA-256、精确 30 资产、27 清单项、Ed25519 验签和官方 Release workflow 的 GitHub 来源证明。私钥仅在签名步骤可用。
- 发布顺序：先将准确版本 commit 推送 develop，等待完整 CI 全绿，再快进 master 并推送新标签。源 CI 不存在、过期、失败或产物不完整时不发布；在可信分支对同一 SHA 重新运行完整 CI（必要时使用 workflow_dispatch），确认全部成功和产物完整后重跑该 Release。不得把标签改到未经用户确认的其他提交。

## 1.7.0 起的正式签名发行约定（1.6.0 为候选）

1.7.0 及之后的稳定版本均提供 `SHA256SUMS`、`release-metadata.json` 和二进制 64 字节 Ed25519 `release-metadata.json.sig`。校验清单覆盖所有原有发行附件；签名元数据绑定固定仓库、完整发行标签、Git commit、Key ID 和清单 SHA-256。签名覆盖固定域分隔前缀及元数据原始字节，不允许替代清单或跨版本重放。Release job 生成并自检上述文件，再使用 GitHub Artifact Attestations 对发行附件作构建来源证明。原有 23 项附件在 P3 增加为 25 项；1.7.0 用 6 个 Tauri Full/Lite 资产替换 3 个 Electron 资产，合计 28 项（25 项 SHA256SUMS 记录）；1.7.0–1.7.2 的发行工作流为 9 jobs。 1.7.2 增加 macOS Full/Lite DMG 两个手动安装资产（共 30 个附件、27 条 SHA256SUMS），两者也进入相同 Ed25519 签名和构建来源证明；OTA 资产选择仍仅匹配 ZIP，不升级到 DMG。容器镜像继续由原有 GHCR workflow 独立发布；本签名覆盖 Release 附件而非容器镜像的标签。

**签名不等于 OS 商业签名或公证。** Windows Authenticode、macOS Developer ID 与 Notarization 仍不在本次范围。

## 信任锚与密钥

复用既有官方 Ed25519 插件发行密钥，使用独立签名域，避免插件签名被当作发行签名使用。仅将已经公开的 1.5.0 官方 Key ID 和公钥固定在源码（1.5.0 Release 的 `wepush-provider-trusted-key-1.5.0.env`，GitHub API 与文件 SHA-256 一致）。发布步骤读取既有 GitHub Actions Secrets，派生公钥且要求与固定锚一致，否则失败关闭；不接受远程发行同时提供的任意公钥作为信任根。没有增加远程密钥、修改已有 Secret 或把私钥写到文件。若实际签名配置已轮换，必须在受信源码中审阅变更、通过独立可信发布路径部署新信任锚后才能使用新钥；不能从失败更新的同一下载源自动引入新钥。现有私钥仍应最小权限、隔离且仅用于发行；若今后引入单独发行专用密钥，需经过相同信任锚轮换流程。

## 验证与升级

- 新 Desktop 验证元数据和签名后才信任 SHA-256，限制下载元数据大小，校验版本/仓库/文件名；缺失、不完整或被篡改时拒绝自动下载与安装。已下载缓存也会重新验证，安装前继续复验文件摘要。更新源和安装回滚保持既有行为。
- 1.7.0 之前的正式 Release 没有此发行元数据签名；新更新器不允许版本降级。此前旧更新器仅支持原有 SHA-256，不会自动获得新的验签能力：首次采用新机制时，建议从独立可信渠道获得可信源码/公钥或验证 GitHub 来源证明，再手动安装新版本。新版本安装后，目标 >=1.6.0 不允许降级为 SHA-256-only 校验。旧版本的历史附件不重写。
- 要手动验签，准备独立可信的源码 checkout，将同一[正式 Release](https://github.com/rememberber/WePush/releases/tag/next-v1.8.0)中的 `release-metadata.json`、`release-metadata.json.sig`、`SHA256SUMS` 与所需安装包放入独立的 `release-download` 目录。使用 Node 24+ 在独立可信源码仓库根目录执行，示例为 macOS Full DMG：
  ```sh
  node next/scripts/verify-release-signature.mjs ./release-download next-v1.8.0
  # 再用 SHA256SUMS 中目标附件的摘要逐一校验下载文件。
  shasum -a 256 ./release-download/wepush-next-desktop-tauri-1.8.0-macos-arm64.dmg
  grep "wepush-next-desktop-tauri-1.8.0-macos-arm64.dmg$" ./release-download/SHA256SUMS
  # 使用 GitHub CLI 从 GitHub 核验具体文件的构建来源：
  gh attestation verify ./release-download/wepush-next-desktop-tauri-1.8.0-macos-arm64.dmg --repo rememberber/WePush --signer-workflow rememberber/WePush/.github/workflows/next-release.yml
  ```
  仅从下载包中获取公钥及验证工具无法独立证明来源。GitHub attestation 说明见 [官方指南](https://docs.github.com/en/actions/how-tos/secure-your-work/use-artifact-attestations/use-artifact-attestations)。

## 架构支持边界

继续支持公开现有 Desktop：macOS arm64、Windows x64、Linux x64；Service/Agent 容器已有 amd64/arm64，精简 Java 包可在有兼容 Java 25 Runtime 的架构自部署。本次未承诺或生成 macOS Intel / Linux ARM64 原生桌面发行，后续需先建立对应真实 runner、JDK/runtime、Tauri 打包和自动更新/回滚实测矩阵，再启用新资产，避免仅调整文件名而误报兼容。

## Tauri 1.7.0 的首次过渡

旧 Electron 更新器不选择 Tauri 资产。首次迁移需手动下载签名校验包、保留旧应用并恢复离线校验备份。Tauri Full/Lite 各自只更新同一版型，签名独立于 Apple 商业签名；macOS 使用 ad-hoc 签名，Gatekeeper 和系统权限仍适用。不能保证未公证程序在所有 macOS 环境都无提示或可自动安装。见 [Tauri 迁移](tauri-migration.md)。
