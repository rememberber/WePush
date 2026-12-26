# 生产可靠性与回执边界

## 受理不等于送达

Run 及 Item 的原有 `state`、计数和 CSV 列保持兼容。执行成功仅说明试运行验证通过或渠道接受提交，不保证进入收件箱、设备展示、短信到达或用户已读。1.5 起 Run Items API 增加可选的 `submissionStatus`（VALIDATED / ACCEPTED / FAILED / UNKNOWN / UNSENT / SKIPPED）、`deliveryStatus`（NOT_APPLICABLE / NOT_VERIFIED / UNKNOWN）及 `receiptReference`（有渠道标识时）。旧服务不返回新增字段；CSV 仍保留历史结构，应依据所属 Run 的 dryRun 解释 SUCCEEDED。只有真实渠道提供可靠的送达事件后才能声称送达，当前不会这样标记。

渠道回执查询/对账参考：

| 渠道 | 可用标识 | 送达核验 |
| --- | --- | --- |
| 阿里云短信 | BizId | 官方控制台/QuerySendDetails，按账号权限及手机号/时间核对 |
| 金山云短信 | Sid | 官方控制台/短信详单核对 |
| 运营商 CMPP/SGIP/SMGP/SMPP | 网关提交 ID（长短信可能多分片） | 网关回执通道，由运营商合同/协议和账号权限决定 |
| Tencent SMS、Huawei SMS、JPush/JSMS | 渠道返回的 receiptReference（存在时） | 各自官方控制台或授权查询/回执；仅有标识不会自动转为已送达 |
| HTTP、SMTP、企业机器人等 | 请求关联 ID（若提供） | 依赖目标系统/邮箱服务器/渠道记录；HTTP 2xx 或 SMTP 受理不是送达 |

回执标识仅作为人工对账入口，没有公网匿名回执 API，也没有未经授权的后台轮询。应保护账号凭证、收件人和消息内容，不将原始渠道响应当作回执。对于旧记录依据已持久化的 BizId、Sid 或网关 ID 提供关联标识。对账前不得以 UNKNOWN 自动重发。

## 超时、限流和恢复

- 只有明确失败且 provider 标记可重试，且预算与截止时间允许，才执行自动重试；UNKNOWN（发送后断网、超时、插件异常导致结果未知）永不自动重发，即使插件标记 retryable。兼容读取旧 retryTimeouts 配置，但不绕过这一安全规则。
- Retry-After 超过当前 Item 剩余预算不会增加重试计数。等待限流期间取消或到期且未调用渠道的 Item 标记 UNSENT，不伪造一次尝试。
- 故障后的重试需要在 Run 结果中检查范围与风险，再执行要求确认的重试操作。实际提交不保证幂等；外部渠道没有幂等键支持时，与渠道对账后才可重发。
- 进程重启、网络断开、Agent 路径中断时应检查 Run 状态、持久化结果与日志，而不是重新创建任务。便携式服务应先停止再备份。休眠唤醒后通过健康检查确认恢复情况；没有断网检测就绪或送达证据时不作成功推断。

## 可重复回归

CI 默认执行 Core Engine 100,000 条生成式受众的有界分批回归、暂停/恢复和取消、失败分类与计数守恒；增加模拟断网异常、可重试 UNKNOWN 防重、限流截止和 Retry-After 超期计数，真实回环 HTTP 收包后断连与确定性时钟跳跃（模拟休眠唤醒期间截止时间经过），以及 Service 10,002 行合成 CSV 跨批去重和幂等提交、Dry Run 与 provider 受理 API 的区别。所有用例均使用合成数据；真实 HTTP 仅在 loopback 测试服务器，禁止访问实际渠道。Service 已有 RemoteRunGrpcIntegrationTest 验证断连 Agent 租约过期、恢复后由替换 Agent 接管且旧租约被拒绝。发布 CI 还使用独立数据目录执行三平台真实桌面业务回归。物理设备睡眠/唤醒及真实运营商送达时延仍需要有授权的实机/账号验证，不能由 mock 替代。
