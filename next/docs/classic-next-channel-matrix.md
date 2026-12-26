# Classic / Next 渠道兼容矩阵（1.5.0 渠道基线及 P3 迁移扩展）

Classic 的消息类型是 27 项；Next 的 Provider 是协议接入及能力单元，并非一一对应。
Next 1.5.0 有 14 个内置 Provider、4 个可独立安装的签名运营商 Provider 插件。表中「支持发送」仅意味着可通过对应的 Next Schema 创建账号、消息、受众并试运行/发送；不代表所有 Classic 参数、旧 API、回调、模板和媒体功能兼容。**自动迁移**指 1.4.0 开始的只读 Classic SQLite 迁移，有额外条件，迁入账号默认停用。

| Classic 类型 ID / 渠道 | Next Provider / 支持范围 | 自动迁移 |
| --- | --- | --- |
| 1 公众号模板 | wepush.wechat.official / TEMPLATE | 条件支持 |
| 2 小程序旧模板 | 旧接口停用，改用小程序订阅 | 不支持 |
| 3 公众号客服 | wepush.wechat.official / CUSTOM | 条件支持 |
| 4 公众号客服优先 | wepush.wechat.official / 客服，优先/回退组合不支持 | 手动拆分 |
| 5 阿里云短信 | wepush.sms.aliyun | 条件支持 |
| 6 网易云信短信 | 暂无内置接入 | 不支持 |
| 7 腾讯云旧短信 | 改用 wepush.sms.tencent (API 3.0，非旧 SDK) | 手动重配 |
| 8 云片网短信 | 暂无内置接入 | 不支持 |
| 9 又拍云短信 | 暂无内置接入 | 不支持 |
| 10 华为云短信 | wepush.sms.huawei / X-WSSE 单模板 SMS | 条件支持（P3） |
| 11 E-Mail | wepush.email.smtp | 条件支持 |
| 12 企业微信 | wepush.wecom.app；群机器人另有 wepush.bot.wecom | 条件支持应用 |
| 13 HTTP 请求 | wepush.http / 账户级 URL 和鉴权 | 手动重配 |
| 14 钉钉 | wepush.bot.dingtalk / 机器人 | 条件支持机器人 |
| 15 百度云短信 | 暂无内置接入 | 不支持 |
| 16 七牛云短信 | 暂无内置接入 | 不支持 |
| 17 小程序统一服务 | wepush.wechat.mini / UNIFORM | 手动重建 |
| 18 小程序订阅 | wepush.wechat.mini / SUBSCRIBE | 条件支持 |
| 19 公众号订阅 | wepush.wechat.official / SUBSCRIBE | 条件支持 |
| 20 腾讯云短信 3.0 | wepush.sms.tencent / SendSms 2021-01-11 | 条件支持（P3） |
| 21 榛子云短信 | 暂无内置接入 | 不支持 |
| 22 Luosimao 短信 | 暂无内置接入 | 不支持 |
| 23 极光短信 | wepush.sms.jiguang / 单条模板 SMS | 条件支持（P3） |
| 24 极光推送 | wepush.push.jiguang / registration_id 定向通知，Android/iOS | 条件支持（P3，仅无标题/扩展字段） |
| 25 飞书机器人 | wepush.bot.feishu | 条件支持 |
| 26 运营商协议短信 | wepush.sms.cmpp / wepush.sms.smgp / wepush.sms.sgip / wepush.sms.smpp（插件） | 手动安装插件、配置 |
| 27 金山云短信 | wepush.sms.ksyun | 条件支持 |

P3 对四个渠道提供受限的 Classic 自动转换，必须满足官方端点、账号及消息兼容条件，详见迁移指南；不会假定旧 API 的凭据有效。未适配渠道可以在确认接口与安全风险后自行使用通用 HTTP Provider 或开发插件。详见 [Classic 迁移](classic-migration.md)。

## 新增渠道配置

- 腾讯云短信：SecretId、保存在 Secret Store 中的 SecretKey、SdkAppId、地域、审核模板 ID、签名（按短信模板要求），受众为 E.164 手机号（如 `+8613800138000`）；模板参数 JSON 字符串数组，按照审核模板的顺序。TC3-HMAC-SHA256 签名，固定官方 HTTPS 发送端点。参考 [SendSms](https://cloud.tencent.com/document/product/382/55981)、[API v3 签名](https://intl.cloud.tencent.com/document/api/1030/32176)。
- 华为云短信：AppKey / Secret Store AppSecret、应用接入地域（cn-north-4/ap-southeast-1）、渠道号 sender、审核模板 ID、签名（通用模板按需提供）；E.164 手机号和字符串数组参数。使用 X-WSSE 鉴权及官方 HTTPS 端点。参考 [发送短信](https://support.huaweicloud.com/api-msgsms/sms_05_0001.html)、[鉴权](https://support.huaweicloud.com/api-msgsms/sms_05_0046.html)。
- 极光推送：AppKey / Secret Store Master Secret、通知文本、平台（all 表示 Android + iOS，也可单独选 android/ios）、APNs 生产环境开关、TTL；受众必须是 registrationId，禁止无目标广播。暂不支持别名、Tag 广播、富媒体、自定义透传、消息撤回和回执查询。参考 [REST API](https://docs.jiguang.cn/jpush/server/push/rest_api_v3_push)。
- 极光短信：AppKey / Secret Store Master Secret、数字模板 ID、可选数字签名 ID，模板参数对象（模板变量名 → 字符串），受众为国内 11 位手机号。支持模板短信而非验证码生成/验证、语音或定时供应商 API。参考 [短信发送 API](https://docs.jiguang.cn/jsms/server/rest_api_jsms)。

四渠道的 Dry Run 不调用远端、不读取真实密钥；连接测试仅验证引用密钥可解析，**不验证供应商账号可发送**。没有真实发送测试。每个任务项独立向供应商提交一个收件人，HTTP 和业务层均检查响应，仅在有明确受理 ID 时记为受理成功，并保留供应商消息 ID 作为回执关联 ID。供应商受理并不代表手机/应用已送达；本版不实现上述四渠道的回执回调或主动查询。超时、断连、服务端异常和不完整/矛盾响应按 UNKNOWN 处理，不自动重发；明确拒绝或限流也不会自动重发，以免重复发送或计费。为避免凭据外发，不允许用户指定任意 URL 或跟随重定向。
