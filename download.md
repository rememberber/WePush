# 下载 WePush

仅推荐从项目准确版本的官方 GitHub Release 下载。Classic 与 Next 是独立产品，数据和自动更新通道不共享。

## WePush Classic 5.4.2

[正式 Release](https://github.com/rememberber/WePush/releases/tag/v5.4.2) 提供以下官方安装包：

| 系统 | 推荐首次安装 | 其他官方格式 |
| --- | --- | --- |
| macOS Apple Silicon | [DMG](https://github.com/rememberber/WePush/releases/download/v5.4.2/WePush-5.4.2-mac-apple-silicon.dmg) | [PKG](https://github.com/rememberber/WePush/releases/download/v5.4.2/WePush-5.4.2-mac-apple-silicon.pkg) · [TAR.GZ](https://github.com/rememberber/WePush/releases/download/v5.4.2/WePush-5.4.2-mac-apple-silicon.tar.gz) |
| macOS Intel | [DMG](https://github.com/rememberber/WePush/releases/download/v5.4.2/WePush-5.4.2-mac-intel.dmg) | [PKG](https://github.com/rememberber/WePush/releases/download/v5.4.2/WePush-5.4.2-mac-intel.pkg) · [TAR.GZ](https://github.com/rememberber/WePush/releases/download/v5.4.2/WePush-5.4.2-mac-intel.tar.gz) |
| Windows x64 | [EXE](https://github.com/rememberber/WePush/releases/download/v5.4.2/WePush-5.4.2-windows-x64.exe) | [MSI](https://github.com/rememberber/WePush/releases/download/v5.4.2/WePush-5.4.2-windows-x64.msi) · [便携 ZIP](https://github.com/rememberber/WePush/releases/download/v5.4.2/WePush-5.4.2-windows-x64.zip) |
| Linux x64 | [DEB](https://github.com/rememberber/WePush/releases/download/v5.4.2/WePush-5.4.2-linux-x64.deb) | [RPM](https://github.com/rememberber/WePush/releases/download/v5.4.2/WePush-5.4.2-linux-x64-1-64.rpm) · [便携 TAR.GZ](https://github.com/rememberber/WePush/releases/download/v5.4.2/WePush-5.4.2-linux-x64.tar.gz) |

完整包内置 Java 25。Mac 应用推荐由已验证 DMG 拖入 Applications。Classic 专用 `classic-update-*.zip` 和签名清单是自动更新资产，不作为普通首装包推荐。手动安装文件可使用 GitHub CLI 验证构建来源，例如：

```bash
gh attestation verify ./WePush-5.4.2-mac-apple-silicon.dmg --repo rememberber/WePush --signer-workflow rememberber/WePush/.github/workflows/build-installers.yml
```

[Classic 使用与迁移指南](docs/classic-product-guide.md) · [安全重启更新约定](RELEASE_CONVENTIONS.md#classic-515-起的安全重启更新)

## WePush Next 1.8.0

[正式 Release](https://github.com/rememberber/WePush/releases/tag/next-v1.8.0) · [Full / Lite / Service / SDK 详细下载表](next/README.md#下载与安装)

Next 桌面官方原生发行支持 macOS Apple Silicon、Windows x64、Linux x64。Full 内置便携后端和 Java，Lite 连接已有本机或远程 HTTPS Service。Service 和 Agent OCI 镜像提供 Linux amd64、arm64。首次安装前按[发行安全指南](next/docs/release-security.md#验证与升级)验证固定 Ed25519 公钥签名元数据及清单，再校验目标附件的 SHA-256。

## 旧版本与历史记录

[GitHub 全部发行](https://github.com/rememberber/WePush/releases) · [Gitee 历史镜像](https://gitee.com/zhoubochina/WePush/releases)

以下保留的是 2017—2021 年历史自建 HTTP 下载地址，**不是当前安装推荐或可信更新入口**；未验证完整性与当前可用性。应优先使用官方 GitHub Release，不应绕过系统安全提示运行旧资产。仅作历史查阅。

### 旧版自建下载地址（历史存档）

<details>
<summary>Windows</summary>

[WePush-v4.4.0_210221-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-v4.4.0_210221-x64-Setup.exe)  
[WePush-v4.3.0_210123-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-v4.3.0_210123-x64-Setup.exe)  
[WePush-v4.2.5_210117-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-v4.2.5_210117-x64-Setup.exe)  
[WePush-v4.2.4_201222-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-v4.2.4_201222-x64-Setup.exe)  
[WePush-v4.2.3_201210-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-v4.2.3_201210-x64-Setup.exe)  
[WePush-v4.2.2_201208-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-v4.2.2_201208-x64-Setup.exe)  
[WePush-v4.2.1_200308-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-v4.2.1_200308-x64-Setup.exe)  
[WePush-v4.2.0_191129-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-v4.2.0_191129-x64-Setup.exe)  
[WePush-v4.1.1_191027-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-v4.1.1_191027-x64-Setup.exe)  
[WePush-v4.1.0_190930-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-v4.1.0_190930-x64-Setup.exe)  
[WePush-v4.0.0_190928-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-v4.0.0_190928-x64-Setup.exe)  
[WePush-v3.9.0_190915-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-v3.9.0_190915-x64-Setup.exe)  
[WePush-v3.8.0_190909-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-v3.8.0_190909-x64-Setup.exe)  
[WePush-v3.7.0_190904-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-v3.7.0_190904-x64-Setup.exe)  
[WePush-v3.6.3_190825-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-v3.6.3_190825-x64-Setup.exe)  
[WePush-v3.6.2_190811-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-v3.6.2_190811-x64-Setup.exe)  
[WePush-v3.6.1_190728-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-v3.6.1_190728-x64-Setup.exe)  
[WePush-with-jre-v3.6.1_190728-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-with-jre-v3.6.1_190728-x64-Setup.exe)  
[WePush-v3.6.0_190721-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-v3.6.0_190721-x64-Setup.exe)  
[WePush-with-jre-v3.6.0_190721-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-with-jre-v3.6.0_190721-x64-Setup.exe)  
[WePush-v3.5.0_190713-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-v3.5.0_190713-x64-Setup.exe)  
[WePush-with-jre-v3.5.0_190713-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-with-jre-v3.5.0_190713-x64-Setup.exe)  
[WePush-v3.4.2_190630-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-v3.4.2_190630-x64-Setup.exe)  
[WePush-with-jre-v3.4.2_190630-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-with-jre-v3.4.2_190630-x64-Setup.exe)  
[WePush-v3.4.1_190624-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-v3.4.1_190624-x64-Setup.exe)  
[WePush-with-jre-v3.4.1_190624-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-with-jre-v3.4.1_190624-x64-Setup.exe)  
[WePush-v3.4.0_190619-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-v3.4.0_190619-x64-Setup.exe)  
[WePush-with-jre-v3.4.0_190619-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-with-jre-v3.4.0_190619-x64-Setup.exe)  
[WePush-v3.3.0_190608-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-v3.3.0_190608-x64-Setup.exe)  
[WePush-with-jre-v3.3.0_190608-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-with-jre-v3.3.0_190608-x64-Setup.exe)  
[WePush-v3.2.1_190603-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-v3.2.1_190603-x64-Setup.exe)  
[WePush-with-jre-v3.2.1_190603-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-with-jre-v3.2.1_190603-x64-Setup.exe)  
[WePush-v3.2.0_190601-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-v3.2.0_190601-x64-Setup.exe)  
[WePush-with-jre-v3.2.0_190601-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-with-jre-v3.2.0_190601-x64-Setup.exe)  
[WePush-v3.1.0_190524-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-v3.1.0_190524-x64-Setup.exe)  
[WePush-with-jre-v3.1.0_190524-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-with-jre-v3.1.0_190524-x64-Setup.exe)  
[WePush-v3.0.0_190516-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-v3.0.0_190516-x64-Setup.exe)  
[WePush-with-jre-v3.0.0_190516-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-with-jre-v3.0.0_190516-x64-Setup.exe)  
[WePush-v2.3.3_190107-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-v2.3.3_190107-x64-Setup.exe)  
[WePush-with-jre-v2.3.3_190107-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-with-jre-v2.3.3_190107-x64-Setup.exe)  
[WePush-v2.3.2_181227-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-v2.3.2_181227-x64-Setup.exe)  
[WePush-with-jre-v2.3.2_181227-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-with-jre-v2.3.2_181227-x64-Setup.exe)  
[WePush-v2.3.1_180721-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-v2.3.1_180721-x64-Setup.exe)  
[WePush-with-jre-v2.3.1_180721-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-with-jre-v2.3.1_180721-x64-Setup.exe)  
[WePush-v2.3.0_180714-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-v2.3.0_180714-x64-Setup.exe)  
[WePush-with-jre-v2.3.0_180714-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-with-jre-v2.3.0_180714-x64-Setup.exe)  
[WePush-v2.2.1_180625-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-v2.2.1_180625-x64-Setup.exe)  
[WePush-with-jre-v2.2.1_180625-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-with-jre-v2.2.1_180625-x64-Setup.exe)  
[WePush-v2.2.0_180516-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-v2.2.0_180516-x64-Setup.exe)  
[WePush-with-jre-v2.2.0_180516-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-with-jre-v2.2.0_180516-x64-Setup.exe)  
[WePush-v2.1.0_180509-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-v2.1.0_180509-x64-Setup.exe)  
[WePush-with-jre-v2.1.0_180509-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-with-jre-v2.1.0_180509-x64-Setup.exe)  
[WePush-v2.0.2_180401-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-v2.0.2_180401-x64-Setup.exe)  
[WePush-with-jre-v2.0.2_180401-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-with-jre-v2.0.2_180401-x64-Setup.exe)  
[WePush-v2.0.1_180401-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-v2.0.1_180401-x64-Setup.exe)  
[WePush-with-jre-v2.0.1_180401-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-with-jre-v2.0.1_180401-x64-Setup.exe)  
[WePush-v2.0.0_180319-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-v2.0.0_180319-x64-Setup.exe)  
[WePush-with-jre-v2.0.0_180319-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-with-jre-v2.0.0_180319-x64-Setup.exe)  
[WePush-v1.10.0_180316-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-v1.10.0_180316-x64-Setup.exe)  
[WePush-with-jre-v1.10.0_180316-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-with-jre-v1.10.0_180316-x64-Setup.exe)  
[WePush-v1.9.0_180228-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-v1.9.0_180228-x64-Setup.exe)  
[WePush-with-jre-v1.9.0_180228-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-with-jre-v1.9.0_180228-x64-Setup.exe)  
[WePush-v1.8.0_180226-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-v1.8.0_180226-x64-Setup.exe)  
[WePush-with-jre-v1.8.0_180226-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-with-jre-v1.8.0_180226-x64-Setup.exe)  
[WePush-v1.7.0_180226-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-v1.7.0_180226-x64-Setup.exe)  
[WePush-v1.6.0_180222-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-v1.6.0_180222-x64-Setup.exe)  
[WePush-v1.5.0-180209-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-v1.5.0-180209-x64-Setup.exe)  
[WePush-v1.4.0-180209-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-v1.4.0-180209-x64-Setup.exe)  
[WePush-v1.3.0-180207-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-v1.3.0-180207-x64-Setup.exe)  
[WePush-v1.2.0-170831-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-v1.2.0-170831-x64-Setup.exe)  
[WePush-v1.0.1-170626-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-v1.0.1-170626-x64-Setup.exe)  
[WePush-v1.0.0-170622-x64-Setup.exe](http://download.zhoubochina.com/exe/WePush-v1.0.0-170622-x64-Setup.exe)  

</details>

<details>
<summary>Mac OS</summary>

[v_4.4.0_210221.app](http://download.zhoubochina.com/mac/4.4.0.zip)  
[v_4.3.0_210123.app](http://download.zhoubochina.com/mac/4.3.0.zip)  
[v_4.2.5_210117.app](http://download.zhoubochina.com/mac/4.2.5.zip)  
[v_4.2.4_201222.app](http://download.zhoubochina.com/mac/4.2.4.zip)  
[v_4.2.3_201210.app](http://download.zhoubochina.com/mac/4.2.3.zip)  
[v_4.2.2_201208.app](http://download.zhoubochina.com/mac/4.2.2.zip)  
[v_4.2.1_200308.app](http://download.zhoubochina.com/mac/4.2.1.zip)  
[v_4.1.1_191027.app](http://download.zhoubochina.com/mac/4.1.1.zip)  
[v_3.9.0_190915.app](http://download.zhoubochina.com/mac/3.9.0.zip)  
[v_3.6.2_190811.app](http://download.zhoubochina.com/mac/3.6.2.zip)  
[v_3.6.1_190728.app](http://download.zhoubochina.com/mac/3.6.1.zip)  
[v_3.6.0_190721.app](http://download.zhoubochina.com/mac/3.6.0.zip)  
[v_3.5.0_190713.app](http://download.zhoubochina.com/mac/3.5.0.zip)  
[v_3.4.1_190624.app](http://download.zhoubochina.com/mac/3.4.1.zip)  
[v_3.4.2_190630.app](http://download.zhoubochina.com/mac/3.4.2.zip)  
[v_3.4.0_190619.app](http://download.zhoubochina.com/mac/3.4.0.zip)  
[v_3.3.0_190608.app](http://download.zhoubochina.com/mac/3.3.0.zip)  
[v_3.2.1_190603.app](http://download.zhoubochina.com/mac/3.2.1.zip)  
[v_3.2.0_190601.app](http://download.zhoubochina.com/mac/3.2.0.zip)  
[v_3.1.0_190524.app](http://download.zhoubochina.com/mac/v_3.1.0_190524/WePush.app.zip)  
[v_3.1.0_190524-with-jre.app](http://download.zhoubochina.com/mac/v_3.1.0_190524/WePushWithJre.app.zip)  
[v_3.0.0_190516.app](http://download.zhoubochina.com/mac/v_3.0.0_190516/WePush.app.zip)  
[v_3.0.0_190516-with-jre.app](http://download.zhoubochina.com/mac/v_3.0.0_190516/WePushWithJre.app.zip)  
[v_2.3.2_181231.app](http://download.zhoubochina.com/mac/v_2.3.2_181231/WePush.app.zip)  
[v_2.3.2_181231-with-jre.app](http://download.zhoubochina.com/mac/v_2.3.2_181231/WePushWithJre.app.zip)  
[v_2.3.1_180721.app](http://download.zhoubochina.com/mac/v_2.3.1_180721/WePush.app.zip)  
[v_2.3.1_180721-with-jre.app](http://download.zhoubochina.com/mac/v_2.3.1_180721/WePushWithJre.app.zip)  
[v_2.2.0_180516.app](http://download.zhoubochina.com/mac/v_2.2.0_180516/WePush.app.zip)  
[v_2.2.0_180516-with-jre.app](http://download.zhoubochina.com/mac/v_2.2.0_180516/WePushWithJre.app.zip)  
[v_2.1.0_180509.app](http://download.zhoubochina.com/mac/v_2.1.0_180509/WePush.app.zip)  
[v_2.1.0_180509-with-jre.app](http://download.zhoubochina.com/mac/v_2.1.0_180509/WePushWithJre.app.zip)  
[v_2.0.2_180401.app](http://download.zhoubochina.com/mac/v_2.0.2_180401/WePush.app.zip)  
[v_2.0.2_180401-with-jre.app](http://download.zhoubochina.com/mac/v_2.0.2_180401/WePushWithJre.app.zip)  
[v_2.0.1_180401.app](http://download.zhoubochina.com/mac/v_2.0.1_180401/WePush.app.zip)  
[v_2.0.1_180401-with-jre.app](http://download.zhoubochina.com/mac/v_2.0.1_180401/WePushWithJre.app.zip)  
[v_2.0.0_180317.app](http://download.zhoubochina.com/mac/v_2.0.0_180317/WePush.app.zip)  
[v_2.0.0_180317-with-jre.app](http://download.zhoubochina.com/mac/v_2.0.0_180317/WePushWithJre.app.zip)  
[v_1.10.0_180316.app](http://download.zhoubochina.com/mac/v_1.10.0_180316/WePush.app.zip)  
[v_1.10.0_180316-with-jre.app](http://download.zhoubochina.com/mac/v_1.10.0_180316/WePushWithJre.app.zip)  
[v_1.9.0_180228.app](http://download.zhoubochina.com/mac/v_1.9.0_180228/WePush.app.zip)  
[v_1.9.0_180228-with-jre.app](http://download.zhoubochina.com/mac/v_1.9.0_180228/WePushWithJre.app.zip)  
[v_1.8.0_180226.app](http://download.zhoubochina.com/mac/v_1.8.0_180226/WePush.app.zip)  
[v_1.8.0_180226-with-jre.app](http://download.zhoubochina.com/mac/v_1.8.0_180226/WePushWithJre.app.zip)  

</details>

<details>
<summary>Linux</summary>

[v4.2.1_200308](http://download.zhoubochina.com/linux/WePush-4.2.1.zip)  
[v4.2.0_191129](http://download.zhoubochina.com/linux/WePush-4.2.0.zip)  
[v4.1.1_191027](http://download.zhoubochina.com/linux/WePush-4.1.1.zip)  

</details>

<details>
<summary>Portable(各系统通用绿色便携版32/64位)</summary>

[v4.4.0_210221](http://download.zhoubochina.com/linux/WePush-4.4.0.zip)  
[v4.3.0_210123](http://download.zhoubochina.com/linux/WePush-4.3.0.zip)  
[v4.2.5_210117](http://download.zhoubochina.com/linux/WePush-4.2.5.zip)  
[v4.2.4_201222](http://download.zhoubochina.com/linux/WePush-4.2.4.zip)  
[v4.2.3_201210](http://download.zhoubochina.com/linux/WePush-4.2.3.zip)  
[v4.2.2_201208](http://download.zhoubochina.com/linux/WePush-4.2.2.zip)  
[v4.2.1_200308](http://download.zhoubochina.com/linux/WePush-4.2.1.zip)  
[v4.2.0_191129](http://download.zhoubochina.com/linux/WePush-4.2.0.zip)  
[v4.1.1_191027](http://download.zhoubochina.com/linux/WePush-4.1.1.zip)  
[v4.1.0_190930](http://download.zhoubochina.com/linux/WePush-4.1.0.zip)  
[v4.0.0_190928](http://download.zhoubochina.com/linux/WePush-4.0.0.zip)  
</details>
