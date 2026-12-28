# 生产长稳与故障验收

## 可观测指标（P3）

Service 的 Prometheus 端点增加固定名称聚合 Gauge，每分钟采样；没有收件人、消息、账号或 Workspace 标签。采样失败保留上次值，并置 `wepush_metrics_valid=0`，避免把数据库故障误当零积压。HA 多实例共享同一数据库时，**不要 sum 各实例的这些 Gauge**；以 max 去重或按实例监测。

- `wepush_runs_backlog`：PENDING、LEASED、RECOVERING、LOST。
- `wepush_items_failed_recent`、`wepush_items_unknown_recent`、`wepush_items_succeeded_recent`：创建于最近一小时的非 Dry Run 的已持久化计数（不是累计 Counter，不保证真实送达，也不包含一小时前创建的长任务）。
- `wepush_agents_offline`：已注册且当前 OFFLINE 的 Agent 数量，退役 Agent 可能需要调整告警。
- `wepush_metrics_valid` 和 `wepush_metrics_sample_epoch_seconds`：可用性和刷新时间。

告警规则位于 deployment/templates/monitoring/wepush-alerts.yaml，阈值只是示例，应按实际流量、故障预算调整。UNKNOWN 必须先对账，不能自动重发。监控端点仅供可信内部网段，不公开到互联网。

## 长稳验收

GitHub hosted runner 单 job 有运行时长上限，计划定时执行 SQLite/PostgreSQL 每个配置 **1 小时**稳态，并在稳态前执行一次 **100,000 项**持久化 Dry Run；可手工选择 5 分钟或 1 小时及 1,000/100,000 项规模。普通 Next CI 仅执行 5 秒 + 100 项短回归，不重复发行构建。**24 小时连续验收**必须在隔离、允许长时间运行的本机测试环境或 self-hosted runner 执行；不宣称已完成 24h。

在专用环境、项目 next 目录执行（只使用生成的测试 SQLite、随机端口、非真实收件人、Dry Run；输出显示独立临时目录，可在关闭测试 JVM 后清理该目录）：

```sh
# 短回归（100 个持久结果 + 5 秒小任务）
./mvnw --batch-mode -pl service/service-app -am -Dtest=StandaloneSoakIntegrationTest -Dsurefire.failIfNoSpecifiedTests=false -Dwepush.soak.seconds=5 -Dwepush.soak.large.items=100 test
# 100k 规模（只用合成数据；独立测量大任务，随后短时稳态）
./mvnw --batch-mode -pl service/service-app -am -Dtest=StandaloneSoakIntegrationTest -Dsurefire.failIfNoSpecifiedTests=false -Dwepush.soak.seconds=5 -Dwepush.soak.large.items=100000 -Dwepush.soak.large.timeout.seconds=1800 '-Dwepush.test.jvm.args=--enable-native-access=ALL-UNNAMED -Xmx2g' test
# 24h 连续（大任务可单独启用，默认不运行）
./mvnw --batch-mode -pl service/service-app -am -Dtest=StandaloneSoakIntegrationTest -Dsurefire.failIfNoSpecifiedTests=false -Dwepush.soak.seconds=86400 test > soak-24h.log 2>&1
```

验收要求：每次就绪健康及安装 Dry Run 验证成功；持续提交合成业务 Dry Run，结果必须在 20 秒内 SUCCEEDED 且成功计数为 1，失败/未知/未发送/跳过/重试为 0；重复提交同一幂等键返回同一 Run；采样堆使用不得超过最大堆的 95%，结束时积压 ≤1、生产 UNKNOWN/失败为 0、指标有效。规模测试必须遍历所有实际持久化结果的分页，校验唯一 ID、完整计数、SUCCEEDED / VALIDATED / NOT_APPLICABLE 且无回执引用。**仅允许 0–100,000 合成记录**，规模超时 20–3,600 秒，稳态时长 5–86,400 秒。不调用真实渠道、没有实际发送或定时任务；不能用这些测试结果宣称生产通道吞吐量或硬件 SLA。

成功报告写入 `service/service-app/target/quality-reports/synthetic-soak.json`，记录实际起止、毫秒、采样堆峰值/最大堆、JVM/CPU 配置、健康检查数、稳态计数、大任务规模和结果分页、GitHub 提交（本机运行标注 local-not-attested）、积压与指标可用性。托管长稳工作流上传成功报告及 JUnit 日志；普通 CI 将短回归报告写入 job summary，不会改变严格的发行物集合。

故障矩阵：已有真实回环 HTTP 收包后断连、确定性时钟跳跃、gRPC Agent 断开租约恢复/替换与 Fence、SQLite/PostgreSQL 数据库迁移及三平台独立便携后端持久化恢复验证纳入回归。测试固定使用合成数据，不修改真实服务或物理设备睡眠。真实 1h/24h 结果、真实故障切换耗时及物理设备休眠恢复必须另行实际运行并记录，不以短回归代替。

## 当前开发候选实测

2026-12-26，1.6.0 隔离 SQLite 实际 60 秒短回归：225 次健康/指标检查、57 次 Dry Run、采样峰值堆 104,624,864 字节（约 100 MiB），全部通过。真实 Service 关闭重启及同一幂等键重放回归通过。该结果仅是短时回归，1h/24h 及设备物理休眠尚未实测。

### 1.8.0 开发候选实测（2026-12-28，本机 Mac ARM64 / Java 25）

- 隔离 SQLite Service 实际一次 100,000 个合成受众 Dry Run，以真实 API 创建并读取全部 **200** 页、100,000 个唯一持久化结果；成功 100,000，失败/UNKNOWN/真实发送均为 0。执行 125.365 秒，含创建及逐条校验共 126.975 秒，采样峰值堆 592,088,504 bytes（约 565 MiB；运行 JVM 实际最大堆为 8GiB）。
- 随后实际稳态 5.048 秒，19 次就绪检查，5 次独立小 Dry Run，最终 backlog=0、metrics_valid=1。
- Java 5 项测试方法通过（角色矩阵包括真实 API 的 Viewer、Operator、Admin 三类和跨工作区拒绝/凭据撤销；关闭实际临时 Service 后断连，重启重放同幂等键、读取同一结果）。
- 原生 CI 由既有三平台 Full/Lite 工作流执行；macOS 从 DMG 隔离安装，Linux/Windows 从正式打包的 tar.gz/ZIP 解包启动，记录对应 SHA-256。Full 校验两条 Dry Run、准确回执分类、断连、恢复和重复幂等请求；Lite 不含后端，短时本机只读模拟 Service 检查实际 WebView 连通性。实际物理设备休眠/唤醒、24h、PostgreSQL 100k 及未运行平台的结果仍待独立验收，不标记为通过。
