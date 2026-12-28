# WePush Next 未签名发行说明

WePush Next 当前 `1.8.0` 是稳定的开源自部署版本，但 macOS Desktop/应用包未使用 Apple Developer ID 或 Notarization，Windows Desktop/可执行文件未使用 Authenticode。项目不购买或托管商业代码签名证书；未签名是明确的发行边界，不代表包可以跳过来源和完整性校验。

安装前必须：

1. 只从本项目 GitHub Releases 下载发行物。
2. 按[发行安全指南](docs/release-security.md#验证与升级)使用独立可信源码中的固定官方 Ed25519 公钥验签元数据和清单，再核对目标附件 SHA-256。
3. 核对 Release 标签、版本号和所需平台/架构。
4. 在生产升级前执行备份，并先在等价环境验证恢复。

操作系统可能显示“未知开发者”或类似警告。是否允许运行由部署者依据组织安全策略决定；项目不会要求关闭系统级安全机制，也不会提供绕过安全策略的自动脚本。

从 1.7.0 首个正式签名发行开始，Tauri Desktop 发行元数据使用固定 Ed25519 公钥验签；macOS 包采用 ad-hoc 签名以校验程序完整性，不等于 Apple Developer ID 或公证。系统安全策略仍适用。详见 [发行安全](docs/release-security.md)。

Provider 插件是另一条安全边界：正式模式仍强制校验 SHA-256 清单和 Ed25519 发布者签名。应用发行物不做商业代码签名，不会降低插件签名要求。

WePush 不提供官方公共 SaaS、在线控制面、注册计费订阅、云 KMS 或遥测服务。除用户显式配置的 Provider、远程 Agent、数据库和对象存储连接外，默认 Standalone 不依赖外部网络服务。
