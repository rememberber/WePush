# Classic 5.1.5 依赖升级

本次升级仅作用于仓库根目录 Classic（Java 25），不改变 Next 依赖、数据目录或发行节奏。以 2026-12-27 核验的官方 Maven Central、JetBrains 发行仓库和 WxJava 正式发布为准，优先使用稳定版，不引入 RC、Beta、Milestone 或 Snapshot。

| 组件 | 版本 |
| --- | --- |
| WxJava（公众号、企业微信、小程序） | 4.8.0 |
| Hutool | 5.8.48 |
| OkHttp / Okio | 5.5.1 / 3.19.0 |
| Netty BOM | 4.2.22.Final |
| FlatLaf | 3.8 |
| IntelliJ GUI forms runtime | 263.9005.122 |
| MyBatis / HikariCP | 3.6.0 / 7.1.0 |
| SQLite JDBC / MySQL Connector/J / SQL Server JDBC | 3.55.0.0 / 26.10.0 / 13.6.3.jre11 |
| Apache POI / OpenCSV | 6.0.1 / 5.12.0 |
| Fastjson 兼容层 / Gson / JSONPath | 2.0.67 / 2.15.0 / 3.0.0 |
| Velocity / Tomlj | 2.5 / 2.2.0 |
| Angus Mail / Jakarta Mail API | 2.0.5 / 2.1.5 |
| juniversalchardet | 2.5.2 |
| Guava / Protobuf / Bouncy Castle | 33.8.0-jre / 4.37.1 / 1.87 |
| Logback / SLF4J | 1.6.10 / 2.0.20 |
| Lombok | 1.18.48 |
| 中国移动短信协议库 sms-core | 2.1.13.6 |
| Maven Compiler / Surefire / JavaPackager | 3.16.0 / 3.7.0 / 1.7.6 |

完整版本以 `pom.xml` 与 `mvn dependency:tree` 为准。92 项解析后的 JAR（含测试依赖）逐项核验了稳定版。WxJava 使用官方正式发布 4.8.0，不选择带 B 后缀的构建；Hutool 6.x 尚为里程碑版本，保留最新 5.x 稳定版。JUnit 4.13.2 是当前 JUnit 4 坐标的稳定版本；保留现有测试 API 与 JUnit 4 兼容性，不将尚未迁移的测试假称为 JUnit 6。部分运营商库及老 Commons 坐标没有更高稳定版，保留其最新兼容版本。Netty、Bouncy Castle 等关联模块统一版本，避免传递依赖降级。

## 兼容性与变更

- 邮件：由旧 JavaMail / Hutool 邮件实现切换至 Jakarta Mail + Angus，保留 HTML、抄送、附件、认证与 SSL/TLS 配置；TLS 证书校验不绕过。
- Excel：XLSX 改为 POI 原生流式解析，保留首个工作表、格式化值与空列；旧 XLS 继续采用 HSSF SAX。编码检测使用 juniversalchardet，支持 BOM 和有界文件采样。
- 数据库：MySQL 使用现行 `com.mysql:mysql-connector-j` 坐标，SQL Server 使用 jre11 版驱动；旧服务端、认证或过时 TLS 配置需在升级前实测，未实际连接生产数据库。SQLite 数据仍使用原目录，不需因依赖升级重建。
- GUI：替换旧 `forms_rt` 为 JetBrains 官方 GUI forms runtime，删除不再使用的老私有编码探测库、Quartz 和 AppleJavaExtensions，显式引入 HikariCP；历史 vendored 文件不再参与依赖解析。Maven 只使用官方 Central 和 JetBrains Releases。
- Fastjson：迁移至 2.x 提供的 1.x API 兼容层，而不是继续使用旧 1.2.x 实现。
- 安全与回归：保留签名自动更新和数据保护机制，不使用真实账户、真实收件人或生产推送进行自动测试。

## 本机验证结果

- JDK 25 全量 Maven 回归：84 项全部通过，无失败、错误或跳过；包含本地模拟 SMTP 与 CMPP、SMGP、SGIP、SMPP 协议网关，以及 XLS/XLSX、字符编码、配置与更新回滚。
- Apple Silicon 原生 DMG / PKG / OTA 构建成功，实际 App 中 89 个运行 JAR 与最终解析树完全一致，无旧版残留。
- 隔离的实际 macOS App 启动成功、UI ready 验证与故障回滚均通过，原 SQLite 测试数据保留，零实际业务推送。
- 更新依赖后的 Windows / Linux CI、真实外部数据库和供应商账号尚未验证；正式签名发布也尚未进行。

## 验证方式

```bash
mvn -B -ntp dependency:tree
mvn -B -ntp test -Djava.awt.headless=true
python3 scripts/prepare_jdks.py --targets mac-arm64
mvn -B -ntp package -Pmac-apple-silicon -Djava.awt.headless=true
```

来源：[Maven Central](https://repo.maven.apache.org/maven2/)、[JetBrains Repository](https://www.jetbrains.com/intellij-repository/releases/)、[WxJava Releases](https://github.com/binarywang/WxJava/releases)。
