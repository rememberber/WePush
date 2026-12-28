# WePush 发布约定

## 版本号对齐

发布前请保证以下来源一致：

| 来源 | 示例 |
|------|------|
| `pom.xml` `<version>` | `5.0.5` |
| Git tag | `v5.0.5` |
| `UiConsts.APP_VERSION` | `v_5.0.5` |
| `version_summary.json` `currentVersion` / `versionIndex` / `versionDetailList` | `v_5.0.5` |

说明：运行时版本历史沿用 `v_` 前缀；GitHub Release tag 使用标准 `v{semver}`。

## 自动更新通道

客户端检查：

- `https://raw.githubusercontent.com/rememberber/WePush/master/src/main/resources/version_summary.json`

客户端下载链接：

- `https://raw.githubusercontent.com/rememberber/WePush/master/download_links.json`

`download_links.json` 字段：

- `windows`
- `macSilicon`
- `mac`
- `linux`

## 发布流程

1. 更新 `pom.xml`、`UiConsts.APP_VERSION`、`version_summary.json`
2. 推送 tag：`git tag v5.0.5 && git push origin v5.0.5`
3. GitHub Actions `Build installers` 会：
   - 校验版本元数据
   - 构建 macOS Apple Silicon / macOS Intel / Windows x64 / Linux x64 安装包
   - 创建 GitHub Release 并上传资产
   - 回写 `master` 上的 `download_links.json`

也可在 Actions 页面手动运行 `workflow_dispatch`，用于补传某一平台资产。

## 本地打包

Classic 依赖通过官方 Maven Central 和 JetBrains IntelliJ Platform Releases 解析，无需安装历史 `lib-repo/` 中的私有依赖。具体变更及兼容说明见 [Classic 依赖升级说明](docs/classic-dependency-upgrade.md)：

```bash
python3 scripts/prepare_jdks.py --targets mac-arm64
mvn clean package -Pmac-apple-silicon -Dmaven.test.skip=true
```

支持的 profile：`mac-universal`（默认）、`mac-intel`、`mac-apple-silicon`、`windows-x64`、`linux-x64`。

## Classic 5.1.5 起的安全重启更新

- 首次安装或缺失对应设置时，默认自动检查更新和静默下载；保留明确保存的关闭选择。后台下载不自动安装，继续使用已验证签名及用户确认的重启流程。

- Classic 继续使用 `v{semver}` 标签，Next 的 `next-v*` 和两者数据目录保持独立。首次从 5.1.4 或更早版升级到 5.1.5，须退出旧应用，从官方 GitHub Release 手动安装；5.1.5 起使用新机制。
- `version_summary.json` 仅作为更新提示；更新包从准确版本的 GitHub Release 获取。发行工作流为四个平台打包 `WePush-{version}-classic-update-{platform}.zip`，用实际 Java 更新器解压、验证身份及 macOS ad-hoc 签名。`classic-update-manifest.txt` 和 64 字节 `.sig` 绑定仓库、标签、提交、四个包的大小/ SHA-256，使用固定官方 Ed25519 公钥及独立 Classic 签名域。私钥只在正式发行 job 使用。GitHub 来源证明和原有手动安装附件均保留。
- 传统 `download_links.json` 仅指向普通安装器或旧便携压缩包，绝不指向内部 OTA ZIP。手动补传不允许修改已签名 OTA 资产。正式 Release 已存在时停止，不自动覆盖。
- macOS：可写、名称为 `WePush.app` 的官方完整应用（Apple Silicon/Intel）。Windows/Linux：用户个人目录内可写的官方 `WePush` 便携版、内置 Java Runtime。系统包管理器安装、带卸载器的程序目录、受保护目录、自定义/链接 profile、IDE 启动不进行自动替换，用户仍可打开准确版本的官方发行页手动安装。
- 原应用正常退出后，独立更新 JVM 使用同卷原子目录替换；新的 Classic 先获取 profile 排他锁，在确认数据库迁移、主界面加载后写入版本/随机令牌绑定的 ready 文件，再启动定时任务与 AI 接入。更新前停止接受新推送且执行中的任务存在时不启动替换。仅在确认旧程序可恢复且目标未运行时回滚；若数据变化或启动结果不确定，保留旧/新程序和备份，不强杀、不自动覆盖业务数据。
- 旧应用及升级前 `WePush.db`、WAL/SHM、`config/config.setting` 只保存到私有更新暂存目录；成功且确认就绪超过 7 天的暂存，以及过期旧包/残缺下载超过 24 小时由每日静默清理回收。未确认、失败、未知或用户文件不清理。若新版本修改过数据后未就绪，旧版会显示恢复说明并拒绝打开可能已迁移的数据。优先重新安装兼容新版；确需恢复旧版时，先关闭所有 Classic 实例、另存现有数据，再审阅暂存目录 `profile-backup` 中的数据库和配置快照，恢复完成且确认版本匹配后才移除 `~/.WePush5/classic-updates/recovery-required.properties`。无 Apple Developer ID/公证，不关闭系统安全校验。
