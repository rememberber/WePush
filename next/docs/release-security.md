# 发行签名、来源证明与更新安全

## 1.6.0 起的发行约定

1.7.0 及之后的稳定版本均提供 `SHA256SUMS`、`release-metadata.json` 和二进制 64 字节 Ed25519 `release-metadata.json.sig`。校验清单覆盖所有原有发行附件；签名元数据绑定固定仓库、完整发行标签、Git commit、Key ID 和清单 SHA-256。签名覆盖固定域分隔前缀及元数据原始字节，不允许替代清单或跨版本重放。Release job 生成并自检上述文件，再使用 GitHub Artifact Attestations 对发行附件作构建来源证明。原有 23 项附件在 P3 增加为 25 项；1.7.0 用 6 个 Tauri Full/Lite 资产替换 3 个 Electron 资产，合计 28 项（25 项 SHA256SUMS 记录）；正式工作流仍为 9 jobs。 1.7.2 增加 macOS Full/Lite DMG 两个手动安装资产（共 30 个附件、27 条 SHA256SUMS），两者也进入相同 Ed25519 签名和构建来源证明；OTA 资产选择仍仅匹配 ZIP，不升级到 DMG。容器镜像继续由原有 GHCR workflow 独立发布；本签名覆盖 Release 附件而非容器镜像的标签。

**签名不等于 OS 商业签名或公证。** Windows Authenticode、macOS Developer ID 与 Notarization 仍不在本次范围。

## 信任锚与密钥

复用既有官方 Ed25519 插件发行密钥，使用独立签名域，避免插件签名被当作发行签名使用。仅将已经公开的 1.5.0 官方 Key ID 和公钥固定在源码（1.5.0 Release 的 `wepush-provider-trusted-key-1.5.0.env`，GitHub API 与文件 SHA-256 一致）。发布步骤读取既有 GitHub Actions Secrets，派生公钥且要求与固定锚一致，否则失败关闭；不接受远程发行同时提供的任意公钥作为信任根。没有增加远程密钥、修改已有 Secret 或把私钥写到文件。若实际签名配置已轮换，必须在受信源码中审阅变更、通过独立可信发布路径部署新信任锚后才能使用新钥；不能从失败更新的同一下载源自动引入新钥。现有私钥仍应最小权限、隔离且仅用于发行；若今后引入单独发行专用密钥，需经过相同信任锚轮换流程。

## 验证与升级

- 新 Desktop 验证元数据和签名后才信任 SHA-256，限制下载元数据大小，校验版本/仓库/文件名；缺失、不完整或被篡改时拒绝自动下载与安装。已下载缓存也会重新验证，安装前继续复验文件摘要。更新源和安装回滚保持既有行为。
- 1.6.0 之前旧 Release 没有签名；新更新器不允许版本降级。此前旧更新器仅支持原有 SHA-256，不会自动获得新的验签能力：首次采用新机制时，建议从独立可信渠道获得可信源码/公钥或验证 GitHub 来源证明，再手动安装新版本。新版本安装后，目标 >=1.6.0 不允许降级为 SHA-256-only 校验。旧版本的历史附件不重写。
- 要手动验签，准备独立可信的源码 checkout，下载同一 Release 的元数据、签名、SHA256SUMS 及所需安装包。运行 Node 24+：
  ```sh
  node next/scripts/verify-release-signature.mjs ./downloads next-v1.7.0
  # 再用 SHA256SUMS 中目标附件的摘要逐一校验下载文件。
  shasum -a 256 ./downloads/wepush-next-desktop-tauri-1.7.0-macos-arm64.zip
  # 使用 GitHub CLI 从 GitHub 核验具体文件的构建来源：
  gh attestation verify ./downloads/wepush-next-desktop-tauri-1.7.0-macos-arm64.zip --repo rememberber/WePush --signer-workflow rememberber/WePush/.github/workflows/next-release.yml
  ```
  仅从下载包中获取公钥及验证工具无法独立证明来源。GitHub attestation 说明见 [官方指南](https://docs.github.com/en/actions/how-tos/secure-your-work/use-artifact-attestations/use-artifact-attestations)。

## 架构支持边界

继续支持公开现有 Desktop：macOS arm64、Windows x64、Linux x64；Service/Agent 容器已有 amd64/arm64，精简 Java 包可在有兼容 Java 25 Runtime 的架构自部署。本次未承诺或生成 macOS Intel / Linux ARM64 原生桌面发行，后续需先建立对应真实 runner、JDK/runtime、Tauri 打包和自动更新/回滚实测矩阵，再启用新资产，避免仅调整文件名而误报兼容。

## Tauri 1.7.0 的首次过渡

旧 Electron 更新器不选择 Tauri 资产。首次迁移需手动下载签名校验包、保留旧应用并恢复离线校验备份。Tauri Full/Lite 各自只更新同一版型，签名独立于 Apple 商业签名；macOS 使用 ad-hoc 签名，Gatekeeper 和系统权限仍适用。不能保证未公证程序在所有 macOS 环境都无提示或可自动安装。见 [Tauri 迁移](tauri-migration.md)。
