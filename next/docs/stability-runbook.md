# 生产长稳与故障验收

## 可观测指标（P3）

Service 的 Prometheus 端点增加固定名称聚合 Gauge，每分钟采样；没有收件人、消息、账号或 Workspace 标签。采样失败保留上次值，并置 `wepush_metrics_valid=0`，避免把数据库故障误当零积压。HA 多实例共享同一数据库时，**不要 sum 各实例的这些 Gauge**；以 max 去重或按实例监测。

- `wepush_runs_backlog`：PENDING、LEASED、RECOVERING、LOST。
- `wepush_items_failed_recent`、`wepush_items_unknown_recent`、`wepush_items_succeeded_recent`：创建于最近一小时的非 Dry Run 的已持久化计数（不是累计 Counter，不保证真实送达，也不包含一小时前创建的长任务）。
- `wepush_agents_offline`：已注册且当前 OFFLINE 的 Agent 数量，退役 Agent 可能需要调整告警。
- `wepush_metrics_valid` 和 `wepush_metrics_sample_epoch_seconds`：可用性和刷新时间。

告警规则位于 deployment/templates/monitoring/wepush-alerts.yaml，阈值只是示例，应按实际流量、故障预算调整。UNKNOWN 必须先对账，不能自动重发。监控端点仅供可信内部网段，不公开到互联网。

## 长稳验收

GitHub hosted runner 单 job 有运行时长上限，计划定时执行 SQLite/PostgreSQL 每个配置 **1 小时**，可手工选择 5 分钟或 1 小时。**24 小时连续验收**必须在隔离、允许长时间运行的本机测试环境或 self-hosted runner 执行；不宣称已完成 24h。

在专用环境、项目 next 目录执行（只使用生成的测试 SQLite、随机端口、非真实收件人、Dry Run；输出显示独立临时目录，可在关闭测试 JVM 后清理该目录）：

```sh
# 短回归
./mvnw --batch-mode -pl service/service-app -am -Dtest=StandaloneSoakIntegrationTest -Dsurefire.failIfNoSpecifiedTests=false -Dwepush.soak.seconds=10 test
# 24h 连续，持久输出
./mvnw --batch-mode -pl service/service-app -am -Dtest=StandaloneSoakIntegrationTest -Dsurefire.failIfNoSpecifiedTests=false -Dwepush.soak.seconds=86400 test > soak-24h.log 2>&1
```

验收要求：每次就绪健康及安装 Dry Run 验证成功；持续提交合成业务 Dry Run，结果必须在 20 秒内 SUCCEEDED 且成功计数为 1、失败为 0；重复提交同一幂等键返回同一 Run；采样堆使用不得超过最大堆的 95%，结束时积压 ≤1、生产 UNKNOWN/失败为 0、指标有效；输出持续时长、健康检查数、完成 Run 数及采样峰值堆。记录 JVM、CPU 内存配置、持续时间、Git 提交和报告，阈值不是实际生产容量 SLA。

故障矩阵：已有真实回环 HTTP 收包后断连、确定性时钟跳跃、gRPC Agent 断开租约恢复/替换与 Fence、SQLite/PostgreSQL 数据库迁移及三平台独立便携后端持久化恢复验证纳入回归。测试固定使用合成数据，不修改真实服务或物理设备睡眠。真实 1h/24h 结果、真实故障切换耗时及物理设备休眠恢复必须另行实际运行并记录，不以短回归代替。

## 当前开发候选实测

2026-12-26，1.6.0 隔离 SQLite 实际 60 秒短回归：225 次健康/指标检查、57 次 Dry Run、采样峰值堆 104,624,864 字节（约 100 MiB），全部通过。真实 Service 关闭重启及同一幂等键重放回归通过。该结果仅是短时回归，1h/24h 及设备物理休眠尚未实测。
