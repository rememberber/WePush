# WePush Next 部署与运维

本文是 `1.7.3` 稳定自部署版的可执行部署说明。Standalone 使用 SQLite 和本地 Artifact；用户自建 Server 使用 PostgreSQL、S3-compatible Artifact、两个以上 Service 实例以及外部负载均衡器。Classic 不参与 Next 的构建、安装或运行。WePush 不提供官方托管控制面，所有部署、数据、密钥和备份均由用户掌控；产品边界见[《产品目标、边界与路线图》](product-scope-and-roadmap.md)。

Service 的无认证开发模式仅允许绑定回环地址。任何非回环 HTTP 监听都必须启用 API Security；`server` 模式还会强制 PostgreSQL、S3-compatible Artifact Store 和 Agent gRPC TLS，缺少任一项均启动失败。

## 1. 构建与发行物

要求 JDK 25+、Node.js 24 和 pnpm 11.22.0：

```bash
cd next/ui
pnpm install --frozen-lockfile
pnpm check

cd ..
./scripts/prepare-winsw.sh
./mvnw verify
./mvnw -DskipTests package
```

测试必须先独立通过，`-DskipTests` 只用于之后的发行打包阶段。输出位于：

- `distribution/target/wepush-next-1.7.3.tar.gz`
- `distribution/target/wepush-next-1.7.3.zip`
- 对应 `.sha256` 文件

上面两个归档是使用系统 Java 25+ 的精简包。CI 与 Release 流水线共用 Java Runtime 构建步骤，在 Linux、macOS、Windows Runner 上使用与安装 JDK 精确匹配的 Temurin jmods 和 `jlink --module-path` 生成对应架构的完整包，目录内多出 `runtime/`；两个变体都携带固定摘要的 WinSW 2.12.0，因此 Windows 用户安装时不联网。`prepare-winsw.sh` 只在源码发行构建阶段从上游下载并验证固定长度与 SHA-256。

归档内包含 Service/Agent Fat JAR、生产 WebUI、统一/分组件安装脚本、正式 Backup/Restore/Upgrade、配置模板和 Provider 插件生命周期工具。Desktop 原生目录包在当前操作系统执行：

```bash
cd next/ui
pnpm --filter @wepush-next/desktop package
```

Desktop 打包器使用锁定版本的 Electron，不引入带 Git 构建依赖的额外打包链；缺少 Electron Runtime 时会运行该锁定版本随附的安装脚本。macOS、Windows、Linux 必须分别在目标操作系统打包。
pnpm 已显式信任固定版本 Electron 的原生运行时下载脚本；无法访问 GitHub Release Asset 的网络可在安装依赖时设置受信 `ELECTRON_MIRROR`。按项目明确边界，`1.7.3` 不使用商业签名：macOS 只做 ad-hoc 签名且不提交 Apple Notarization，Windows 不做 Authenticode 签名。系统可能显示未知开发者警告，请只从项目 GitHub Releases 下载并验证 `SHA256SUMS`；详见 [`UNSIGNED-NOTICE.md`](../UNSIGNED-NOTICE.md)。

## 2. Linux Standalone

解压、校验并安装：

```bash
sha256sum wepush-next-1.7.3-linux-x64.tar.gz
tar -xzf wepush-next-1.7.3-linux-x64.tar.gz
sudo ./wepush-next-1.7.3/install/install.sh
```

安装布局：

- 版本目录：`/opt/wepush-next/releases/<version>`
- 原子当前链接：`/opt/wepush-next/current`
- 配置：`/etc/wepush-next/service.env`、`agent.env`
- 数据：`/var/lib/wepush-next/service`、`agent`
- systemd：默认安装 `wepush-next-service`；高级 `all` 模式另安装 `wepush-next-agent`

环境文件由 root 持有，只向相应服务组开放读取。修改配置后执行：

```bash
sudo systemctl restart wepush-next-service
curl --fail http://127.0.0.1:18990/actuator/health/installation
```

备份会停止两个进程以获得 SQLite、Journal、Outbox 和配置的一致快照，并恢复原先处于运行状态的服务：

```bash
sudo /opt/wepush-next/current/install/linux/backup.sh
sudo /opt/wepush-next/current/install/linux/restore.sh --validate-only "$BACKUP_FILE"
sudo /opt/wepush-next/current/install/linux/restore.sh "$BACKUP_FILE" "$BACKUP_SHA256"
sudo /opt/wepush-next/current/install/linux/upgrade.sh release.tar.gz <sha256>
sudo /opt/wepush-next/current/install/linux/uninstall.sh
sudo /opt/wepush-next/current/install/linux/uninstall.sh --purge  # 明确删除配置与数据
```

## 3. macOS Standalone

```bash
sudo ./wepush-next-1.7.3/install/install.sh
launchctl print system/com.fangxuele.wepush-next.service
curl --fail http://127.0.0.1:18990/actuator/health/installation
```

版本、数据、配置和日志分别位于 `/Library/WePushNext`、`/Library/Preferences/wepush-next` 与 `/Library/Logs/WePushNext`。安装器用 LaunchDaemon 托管 Service/Agent，并拒绝覆盖非符号链接的 `current` 路径。
LaunchDaemon 默认以执行 `sudo` 的非 root 用户运行；无人值守安装必须显式设置已存在的 `WEPUSH_SERVICE_USER`，安装器拒绝回退到 root。

```bash
sudo /Library/WePushNext/current/install/macos/backup.sh
sudo /Library/WePushNext/current/install/macos/restore.sh --validate-only "$BACKUP_FILE"
sudo /Library/WePushNext/current/install/macos/restore.sh "$BACKUP_FILE" "$BACKUP_SHA256"
sudo /Library/WePushNext/current/install/macos/upgrade.sh release.zip <sha256>
sudo /Library/WePushNext/current/install/macos/uninstall.sh
```

## 4. Windows Standalone

以管理员 PowerShell 执行：

```powershell
Expand-Archive .\wepush-next-1.7.3-windows-x64.zip .\release
Set-ExecutionPolicy -Scope Process Bypass
& .\release\wepush-next-1.7.3\install\install.ps1
Get-Service WePushNextService
Invoke-WebRequest http://127.0.0.1:18990/actuator/health/installation
```

安装器只使用发行包内的 WinSW 2.12.0，并在安装前再次校验固定长度和 SHA-256；缺失或被修改时失败关闭，不进行在线下载。Service 以低权限 `LocalService` 运行。版本目录位于 `%ProgramFiles%\WePush Next`，配置和数据位于 `%ProgramData%\WePush Next`；该目录移除继承 ACL，只允许 LocalService、SYSTEM 和 Administrators。备份默认写到独立的 `%ProgramData%\WePush Next Backups`。

```powershell
& "$env:ProgramFiles\WePush Next\current\install\windows\backup.ps1"
& "$env:ProgramFiles\WePush Next\current\install\windows\restore.ps1" -ValidateOnly -Archive '<backup>.zip'
& "$env:ProgramFiles\WePush Next\current\install\windows\restore.ps1" -Archive '<backup>.zip' -ExpectedSha256 '<sha256>'
& "$env:ProgramFiles\WePush Next\current\install\windows\upgrade.ps1" -Archive release.zip -ExpectedSha256 <sha256>
& "$env:ProgramFiles\WePush Next\current\install\windows\uninstall.ps1"
```

只有显式 `-Purge` 才删除持久数据。

## 5. Agent Enrollment 与远程运行

Server 管理员在 WebUI 设置页或 API 创建一次性 Enrollment Token，并绑定 Workspace。Agent 第一次启动设置：

```text
WEPUSH_AGENT_ID=agent-east-1
WEPUSH_AGENT_ENROLLMENT_TOKEN=<one-time-token>
WEPUSH_SERVICE_BASE_URL=https://wepush.example.com
WEPUSH_SERVICE_HOST=wepush.example.com
WEPUSH_AGENT_GRPC_PORT=19090
WEPUSH_AGENT_GRPC_PLAINTEXT=false
```

Agent 生成 P-256 私钥，在 HTTPS Enrollment 后保存长期 Credential、客户端证书与 CA；证书或 Credential 距到期不足 14 天时自动轮换。身份文件、私钥、Event Outbox、Completion Outbox 和 Lease Journal 均必须位于持久卷。非回环部署不允许匿名 Agent；gRPC 必须启用 TLS，生产基线要求 mTLS。

## 6. Provider 插件

HTTP、SMTP Email、飞书/钉钉/企微机器人、阿里云短信、微信公众号、小程序和企业微信应用消息是发行包内置 Provider，不需要放入插件目录。内置渠道的账号、SecretRef、最小消息和验证步骤见[《内置 Provider 指南》](provider-guide.md)。

CMPP、SMGP、SGIP 和 SMPP 从 `1.1.0` 起作为独立 Release Asset 交付，文件名为 `wepush-provider-<protocol>-1.7.3.zip` 及对应 `.sha256`。官方签名 Key ID/公钥在同一 Release 的 `wepush-provider-trusted-key-1.7.3.env` 中，并带独立 `.sha256`；它们也全部列入统一 `SHA256SUMS`。插件不会随核心发行包自动启用。先从同一 GitHub Release 下载并同时校验这些文件，再执行 Stage/Activate；不要信任插件 ZIP 内或第三方页面提供的替代公钥。能力边界、源码构建与发布签名说明见 [`plugins/README.md`](../plugins/README.md)。

正式模式必须设置 `WEPUSH_PLUGIN_TRUSTED_KEYS`，格式是 `keyId:Base64Ed25519PublicKey`，多个发布者用逗号分隔。插件 ZIP 包内 `plugin.json` 的 SHA-256 清单与 `signature.ed25519` 必须通过验证；ZIP Slip、共享 API 重复打包、未知签名者和 SPI 不兼容都会导致 Agent 失败关闭。

Linux 应以 Agent 服务账号执行 Stage/Activate，确保文件所有权正确：

```bash
sudo -u wepush-agent /opt/wepush-next/current/plugins/stage.sh provider.zip
sudo -u wepush-agent /opt/wepush-next/current/plugins/activate.sh <pluginId>.zip
sudo -u wepush-agent /opt/wepush-next/current/plugins/rollback.sh <pluginId>.zip
```

Stage 先调用 Agent 的生产校验器读取 `plugin.json`，验证摘要、SPI 和 Ed25519 签名，再以 `<pluginId>.zip` 作为稳定文件名落盘。激活采用版本备份、Supervisor 重启和健康观察；新插件导致 Agent 退出时自动恢复旧包并再次启动。Desktop 的 Providers 页提供相同的本地选择、校验、Stage、Activate 和 Rollback 操作，并通过系统授权写入插件目录。该机制是受控滚动更新，不在 JVM 内热卸载 ClassLoader。

## 7. Server/HA 容器拓扑

### 7.1 版本化 OCI 镜像与 Compose 快速启动

每个 Next 正式发行版本由 Release 流水线使用已经校验 SHA-256 的同版本发行包构建 Service 和 Agent 镜像，发布到 GitHub Container Registry（GHCR），平台为 Linux amd64/arm64。镜像按精确版本标签部署（没有滚动覆盖的 `latest` 标签），包含 OCI version/revision/source 标签；可记录部署时的镜像摘要。首次发布后如果 GHCR 包未设置为公开，请仓库管理员确认 Package visibility 或部署者使用有只读权限的 Registry 凭据；未验证匿名 pull 前不要假设镜像是公开的。

个人或小团队可先采用单节点 SQLite/本地 Artifact/内置执行器 Compose。默认只绑定本机 HTTP，启用 API 鉴权，数据、主密钥和 CA 全部保存在命名数据卷。初次部署请在私人目录建立随机 Bootstrap Token：

```bash
cd next/deployment/container
(umask 077; set -C; printf 'WEPUSH_BOOTSTRAP_TOKEN=%s\n' "$(openssl rand -hex 32)" > .env.quickstart.local)
docker compose --env-file .env.quickstart.local -f compose.quickstart.yaml up -d
curl --fail http://127.0.0.1:18990/actuator/health/readiness
```

浏览器打开 http://127.0.0.1:18990，设置中输入 Bootstrap Token 后验证。请保留 Token、配置和数据卷备份；不要把 Token 发到聊天、提交 Git 或贴出 `docker compose config` 的完整输出。停止容器且保留卷：`docker compose --env-file .env.quickstart.local -f compose.quickstart.yaml down`。升级前停服并一致性备份整个卷，修改精确镜像版本后重新启动并验证 Installation Health；不要盲目使用旧镜像读取已迁移数据库。若本机端口占用，可设置 `WEPUSH_HTTP_PORT`（例如 28990）。此快速启动不面向公网；远程访问应在可信 TLS 反向代理及访问控制后。

如果需要离线/本地构建镜像，先按同一 Release 的 SHA256SUMS 校验官方完整发行包或精简 tar.gz，解压后运行：

```bash
./build-images.sh /path/to/wepush-next-1.7.3 1.7.3
```

该命令只构建本地 Service/Agent 镜像，不推送；无需二次从源码构建，也不会将其他项目目录或密钥带入 Docker context。确认实际版本、来源和摘要再运行。如果镜像不可用或 Registry 网络受限，仍可使用官方发行包的安装脚本。

### 7.2 HA 验收拓扑

`deployment/container/compose.server.yaml` 是本地/验收拓扑：PostgreSQL 18、MinIO、两个无状态 Service 和 HAProxy。HTTP API 通过 `127.0.0.1:18990` 暴露；Agent gRPC 通过本机 `127.0.0.1:19090` TCP 透传，因此 mTLS 端到端保持在 Agent 与 Service 之间。默认拉取版本化镜像；可使用已经构建的同版本镜像。

首次运行：

```bash
cd next/deployment/container
./generate-dev-secrets.sh
docker compose --env-file .env.server.local -f compose.server.yaml up -d
curl --fail http://127.0.0.1:18990/actuator/health/readiness
curl --fail http://127.0.0.1:18990/actuator/prometheus
```

开发脚本生成的 CA/密钥和 `.env.server.local` 已被 `.gitignore` 排除，且拒绝覆盖已有文件。两个 Service 共享：

- PostgreSQL 业务状态、Lease、Service→Agent Outbox、Schedule 与审计事实源；
- Agent CA、API Bootstrap Token、Secret 主密钥和 Artifact 签名密钥；
- MinIO Artifact 对象。

Schedule Scanner 使用 PostgreSQL Advisory Lock 单 Leader；Agent 命令和 Lease Offer 使用持久 outbox，只有持有当前 gRPC 流的实例发送；SSE 以数据库事件日志和周期轮询跨实例补偿。

`1.1.0` 另对 `wepush_run_pending`、`wepush_agent_outbox`、`wepush_run_event` 三个 PostgreSQL Channel 执行 `LISTEN/NOTIFY`，只用于缩短调度、Agent 命令和 SSE 的唤醒延迟。连接断开、通知丢失或重复不得影响正确性，周期扫描、持久 Outbox 与事件游标必须始终保持启用。

除 Compose 验收拓扑外，`deployment/templates/` 提供可复制的 Nginx、Traefik 和 Kubernetes 用户自建模板。模板只描述网络入口、Service 与配置挂载，不创建受项目托管的数据库、对象存储或密钥服务；部署者必须根据自己的域名、证书、StorageClass、Secret 管理和备份方案完成替换。

该 Compose 为本地协议验收拓扑，明确使用 `WEPUSH_S3_SERVER_SIDE_ENCRYPTION=NONE`。正式自建环境应配置对象存储原生 `AES256`，或由部署者在其存储层保证等价的静态加密；WePush 不对接或管理云 KMS。正式环境还必须：

- 使用由部署者负责的 PostgreSQL HA 和备份恢复；
- 在 HTTP API 前终止受信 TLS，保留 gRPC TLS 透传或等价的受控 mTLS 方案；
- 将 Master Key、Agent CA 和其他密钥放入权限受控的只读挂载文件，不使用提交到源码或共享目录的 Compose env 文件；
- 配置 S3 Lifecycle 作为未完成 Multipart 与误删保护的兜底；
- 至少两个 Service 跨故障域部署并配置 Readiness/Prometheus 告警。

停止本地环境：

```bash
docker compose --env-file .env.server.local -f compose.server.yaml down
```

只有确认不再需要测试数据时才执行带 `--volumes` 的删除。

### 7.3 Kubernetes 生产模板与监控

`deployment/templates/kubernetes` 可通过 `kubectl kustomize` 渲染 Service Deployment、ConfigMap、内部 Service、Ingress 和 PDB；先复制到私有部署目录，替换真实域名、外部 PostgreSQL/S3 配置并创建 Secret，绝不要直接应用 placeholder Secret。初始化容器将 CA 私钥从投射 Secret 复制到内存卷并设置仅所有者可读权限；Service 以固定非 root UID 运行、只读根文件系统、无额外 Linux capabilities。第一次部署/升级先将副本数设为 1，待 Flyway、Readiness、Installation Health 完成后扩容；请根据实际存储、备份、节点和网络策略验收。Ingress 只用于 HTTP/TLS；Agent gRPC 通过内网 Service 的 19090 端口 mTLS 连接，服务证书 SAN 必须匹配 Agent 使用的主机名。可选 `agent-statefulset.example.yaml` 为单 Agent 持久化身份、Journal/Outbox，需要单独的 Enrollment Token Secret，不能复用一次性 Token 横向扩容。

`deployment/templates/monitoring` 包含 Prometheus scrape 配置与不可达/无目标告警范例；部署者必须将监控网络限制在私人网络，Ingress 禁止外部访问 actuator/metrics 和运维端点（按所用代理控制器配置访问规则）。HA 应逐实例采集，而不是仅抓取负载均衡地址。Liveness 用来检测进程，Readiness 用来限制流量，Installation Health 仅在安装或升级后验证，不作为频繁 liveness probe。

## 8. `1.1.0` 资源、诊断与 Artifact 运维

- 系统管理员在 WebUI 设置页或 `/api/v1/workspaces/{workspaceId}/policy` 管理 Agent 数、活动 Run、总发送并发、Artifact 容量和默认保留期。首次显式保存策略前，新 Artifact 继续采用已有导出/Agent 分类保留配置；保存后统一使用 Workspace 保留期。调整上限不会删除既有资源；当前使用量超过新上限时拒绝新增操作，直到使用量回落。
- `/api/v1/system/diagnostics` 只允许系统管理员手动生成 ZIP；包内配置、日志摘要和运行状态会移除 Token、Secret、完整 Recipient 与 Provider 敏感响应。诊断包仍应按敏感运维数据保存和传输。
- `/api/v1/system/version-check` 只在用户点击或显式调用时访问 GitHub Releases，筛选稳定的 `next-v*` 版本。它没有后台调度、遥测或自动下载/安装行为；完全离线环境无需配置例外。
- 账号认证熔断可在 Account 对应管理页检查或复位。先确认渠道凭据已经修正；直接复位但不修正根因会再次熔断。
- Agent Presigned Multipart 会话记录在 V17。数据库清理会 Abort 失败/过期会话；S3-compatible Bucket 还必须配置 24 小时终止未完成 Multipart 的 Lifecycle 兜底。不要只删除数据库行而保留对象存储上传会话。

## 9. 升级、恢复与验收

Standalone 升级顺序：一致性备份 → 校验发行 SHA-256 → 展开新版本目录 → 原子切换 `current` → 重启 → Installation Health（Readiness、Flyway 当前版本、内置 Provider 本地 Dry Run）→ 成功保留备份。任一步失败都会切回旧 `current`，用刚生成的备份恢复配置和数据，再验证旧版本；命令以失败状态退出并保留恢复目录供人工审计。Server 滚动升级先执行单实例 Migration Job，再逐个替换 Service，最后滚动 Drain/Restart Agent。

Backup Archive 包含 `BACKUP-MANIFEST`、逐文件 `SHA256SUMS` 和配置/数据 Payload。Restore 在展开前拒绝路径穿越，并要求实际 Payload 文件集合与摘要清单完全一致；替换前保存 `pre-restore-*`，恢复后执行相同 Installation Health，失败时恢复原目录。不要分别恢复数据库和 Master Key。

最低验收项：

1. Readiness 和 Prometheus 可访问。
2. WebUI 能保存 Account/Message/Audience/Job 并启动 Dry Run。
3. SSE 能重连并从 `Last-Event-ID` 回放。
4. Agent Enrollment、Hello/Welcome、Lease、Event Ack、Artifact Commit 和 Run Completion 成功。
5. 停掉一个 Service 后 API、Schedule、SSE 和 Agent 重连仍可恢复。
6. 备份恢复后 SQLite/PostgreSQL、Artifact、Agent Journal/Outbox 与 Secret 主密钥一致。
7. Workspace 配额拒绝与审计一致，认证熔断可观察/复位，诊断包抽查不存在 Token、Secret、完整 Recipient 或未脱敏 Provider 响应。
8. S3 Presigned Multipart 可完成和中止；模拟丢失 PostgreSQL 通知后，轮询仍可推进 Run、Agent Outbox 与 SSE。
