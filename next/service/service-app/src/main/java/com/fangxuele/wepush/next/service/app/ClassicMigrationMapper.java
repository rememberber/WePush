package com.fangxuele.wepush.next.service.app;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fangxuele.wepush.next.core.api.SecretRef;
import com.fangxuele.wepush.next.service.application.AudienceApplicationService;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/** Explicit schema mappings; no Velocity evaluation and no remote/provider calls. */
final class ClassicMigrationMapper {
    static final String VERSION = "0.1.0";
    private static final Pattern SIMPLE_VARIABLE = Pattern.compile("\\$!?\\{(var[0-9]+)}|\\$!?(var[0-9]+)(?![A-Za-z0-9_])");
    private static final Pattern COMPLEX_VELOCITY = Pattern.compile("\\$(?:!?\\{|!?[A-Za-z_])|#(?:if|elseif|else|end|foreach|set|macro|parse|include|evaluate|define|stop|break)\\b|\\{\\{[A-Za-z0-9_.-]+}}");
    private final ObjectMapper json;

    ClassicMigrationMapper(ObjectMapper json) { this.json = json; }

    static String provider(int type) {
        return switch (type) {
            case 1,3,4,19 -> "wepush.wechat.official";
            case 17,18 -> "wepush.wechat.mini";
            case 5 -> "wepush.sms.aliyun";
            case 11 -> "wepush.email.smtp";
            case 12 -> "wepush.wecom.app";
            case 14 -> "wepush.bot.dingtalk";
            case 25 -> "wepush.bot.feishu";
            case 27 -> "wepush.sms.ksyun";
            case 20 -> "wepush.sms.tencent";
            case 10 -> "wepush.sms.huawei";
            case 23 -> "wepush.sms.jiguang";
            case 24 -> "wepush.push.jiguang";
            default -> "";
        };
    }

    static String unsupported(int type) {
        return switch (type) {
            case 2 -> "旧小程序模板接口已停用，请手动改为订阅消息";
            case 6 -> "网易云信短信尚无兼容迁移映射";
            case 7,20 -> "腾讯云短信 3.0 已支持发送，旧凭据和模板尚无自动迁移映射，请手动重配";
            case 8 -> "云片短信尚无兼容迁移映射";
            case 9 -> "又拍云短信尚无兼容迁移映射";
            case 10 -> "华为云短信已支持发送，尚无自动迁移映射，请手动重配";
            case 13 -> "Classic HTTP 代理及逐消息 URL/认证与 Next 模型不同，需要手动配置";
            case 15 -> "百度云短信尚无兼容迁移映射";
            case 16 -> "七牛云短信尚无兼容迁移映射";
            case 21 -> "榛子云短信尚无兼容迁移映射";
            case 22 -> "Luosimao 短信尚无兼容迁移映射";
            case 23,24 -> "极光短信/推送已支持发送，尚无自动迁移映射，请手动重配";
            case 26 -> "运营商协议需要在 Next 安装并配置相应插件，协议凭据不能自动转换";
            default -> "未识别的 Classic 渠道类型 " + type;
        };
    }

    Mapped account(ClassicMigrationReader.Row row, List<ClassicMigrationReader.Row> messages) {
        JsonNode c = object(row.json());
        Map<String,Object> value = new LinkedHashMap<>();
        Map<SecretRef,String> secrets = new LinkedHashMap<>();
        String reason = "导入账号配置，凭据进入加密 Secret Store，账号默认停用待核对";
        switch (row.type()) {
            case 1,3,4,19 -> {
                if (flag(c,"mpUseProxy") || flag(c,"mpUseOutSideAt") || flag(c,"mpManualAt") || flag(c,"mpApiAt"))
                    throw skip("公众号代理/外部 Access Token 设置不能安全转换，需手动配置");
                value.put("appId", require(c,"appId")); secret(value,secrets,"appSecret",require(c,"appSecret"));
                reason += "；回调 token/AES 设置不迁移";
            }
            case 17,18 -> {
                if(flag(c,"maUseProxy")) throw skip("小程序代理设置不能安全转换，需手动配置");
                value.put("appId", require(c,"appId")); secret(value,secrets,"appSecret",require(c,"appSecret"));
                reason += "；回调 token/AES 设置不迁移";
            }
            case 5,27 -> {
                value.put("accessKeyId",require(c,"accessKeyId")); secret(value,secrets,"accessKeySecret",require(c,"accessKeySecret"));
                if(row.type()==27 && !text(c,"region").isBlank()) value.put("region",text(c,"region"));
                reason += "；短信签名随对应消息模板迁移";
            }
            case 20 -> {
                String endpoint=require(c,"endPoint");
                if(!endpoint.equals("sms.tencentcloudapi.com")) throw skip("腾讯云非标准官方端点需手动核对");
                value.put("secretId",require(c,"secretId")); secret(value,secrets,"secretKey",require(c,"secretKey"));
                value.put("sdkAppId",require(c,"sdkAppId")); value.put("region",require(c,"region"));
            }
            case 10 -> {
                var match=Pattern.compile("https://smsapi\\.(cn-north-4|ap-southeast-1)\\.myhuaweicloud\\.com/sms/batchSendSms/v1").matcher(require(c,"accessUrl"));
                if(!match.matches()) throw skip("华为云非支持地域/端点，需手动核对");
                value.put("region",match.group(1)); value.put("appKey",require(c,"appKey"));
                secret(value,secrets,"appSecret",require(c,"appSecret"));
            }
            case 23,24 -> {
                value.put("appKey",require(c,"appKey"));secret(value,secrets,"masterSecret",require(c,"masterSecret"));
            }
            case 11 -> {
                value.put("host",require(c,"mailHost"));
                try { value.put("port",Integer.parseInt(require(c,"mailPort"))); }
                catch(NumberFormatException failure) { throw skip("SMTP 端口无效"); }
                if(flag(c,"mailSSL") && flag(c,"mailStartTLS")) throw skip("SMTP 同时启用 SSL 和 STARTTLS，需确认加密模式");
                value.put("security",flag(c,"mailSSL")?"TLS":flag(c,"mailStartTLS")?"STARTTLS":"NONE");
                if(!flag(c,"mailSSL") && !flag(c,"mailStartTLS")) reason += "；原 SMTP 未开启传输加密，建议启用 TLS 或 STARTTLS 后再启用账号";
                value.put("fromAddress",require(c,"mailFrom"));
                if (!text(c,"mailUser").isBlank()) value.put("username",text(c,"mailUser"));
                if (!text(c,"mailPassword").isBlank()) secret(value,secrets,"password",text(c,"mailPassword"));
            }
            case 12 -> {
                if(flag(c,"privateDep") || !text(c,"baseApiUrl").isBlank() && !text(c,"baseApiUrl").matches("https://qyapi\\.weixin\\.qq\\.com/?"))
                    throw skip("自建企业微信 API 地址不能安全转换");
                value.put("corpId",require(c,"corpId")); secret(value,secrets,"corpSecret",require(c,"secret"));
                try { value.put("agentId",Integer.parseInt(require(c,"agentId"))); }
                catch(NumberFormatException failure) { throw skip("企业微信 agentId 无效"); }
            }
            case 14 -> {
                // A Classic robot webhook lives on the message, not the account. Never guess an endpoint.
                Set<String> hooks = new LinkedHashSet<>();
                for(var message:messages) if(message.accountId()==row.id() && message.type()==14) {
                    JsonNode d=object(message.json());
                    if (!"robot".equals(text(d,"radioType"))) throw skip("钉钉工作通知账号与机器人不兼容");
                    hooks.add(require(d,"webHook"));
                }
                if(hooks.size()!=1) throw skip("钉钉账号没有唯一机器人 Webhook，需按机器人分别配置");
                String hook=hooks.iterator().next();
                validateWebhook(hook,"oapi.dingtalk.com");
                secret(value,secrets,"webhook",hook);
                reason += "；仅迁移机器人 Webhook，不迁移工作应用密钥";
            }
            case 25 -> {
                String hook=require(c,"webhook"); validateWebhook(hook,"open.feishu.cn","open.larksuite.com");
                secret(value,secrets,"webhook",hook);
                if(!text(c,"secret").isBlank()) secret(value,secrets,"signingSecret",text(c,"secret"));
                optional(value,"keyword",text(c,"keyword"));
            }
            default -> throw skip(unsupported(row.type()));
        }
        return new Mapped(value,secrets,reason);
    }

    Mapped message(ClassicMigrationReader.Row row, ClassicMigrationReader.Row account) {
        JsonNode c = object(row.json());
        Map<String,Object> value = new LinkedHashMap<>();
        String reason = "简单 $varN / ${varN} 已转换为 {{varN}}；预览收件人及发送设置不迁移";
        switch (row.type()) {
            case 5,27 -> {
                if(account==null || account.type()!=row.type()) throw skip("短信模板未找到匹配账号签名");
                value.put("signName",require(object(account.json()),"sign"));
                value.put(row.type()==5?"templateCode":"templateId",require(c,"templateId"));
                value.put("templateParamJsonTemplate",toJson(parameters(c,false,false)));
            }
            case 20,10,23 -> {
                if(account==null || account.type()!=row.type()) throw skip("短信模板未找到匹配账号");
                JsonNode a=object(account.json());
                value.put("templateId",require(c,"templateId"));
                if(row.type()==23) value.put("templateParamJsonTemplate",toJson(parameters(c,false,false)));
                else {
                    JsonNode list=c.path("templateDataList");
                    if(!list.isArray()) throw skip("短信模板参数必须为有序数组");
                    List<String> ordered=new ArrayList<>();
                    for(JsonNode item:list) ordered.add(convert(text(item,"value")));
                    value.put("templateParamJsonTemplate",toJson(ordered));
                    if(row.type()==20) optional(value,"signName",text(a,"sign"));
                    else {
                        value.put("sender",require(a,"senderCode"));
                        optional(value,"signName",text(a,"signature"));
                    }
                }
            }
            case 24 -> {
                if(!"registration_id".equals(text(c,"audienceType")) || !text(c,"title").isBlank()
                        || c.path("extrasList").size()>0)
                    throw skip("极光推送仅定向 registration_id、无标题及扩展字段的通知可转换");
                value.put("alert",convert(require(c,"content")));
                value.put("platform","all"); value.put("apnsProduction",flag(c,"apnsProduction"));
            }
            case 11 -> {
                if(!text(c,"files").isBlank()) throw skip("邮件附件为本地文件路径，不能自动迁移；请手动重建模板");
                value.put("subjectTemplate",convert(require(c,"title")));
                value.put("htmlBodyTemplate",convert(require(c,"content")));
                String cc=text(c,"cc");
                if(!cc.isBlank()) {
                    if(!cc.matches("[^\\s,;<>@]+@[^\\s,;<>@]+\\.[^\\s,;<>@]+")) throw skip("动态/多值邮件抄送需要手动确认");
                    value.put("cc",List.of(cc));
                }
            }
            case 1,18,19 -> {
                Map<String,Object> payload=new LinkedHashMap<>();
                payload.put("template_id",require(c,"templateId"));
                if(row.type()==1) optional(payload,"url",convert(text(c,"url")));
                else optional(payload,"page",convert(text(c,row.type()==18?"page":"url")));
                String appId=text(c,"maAppid"), page=text(c,"maPagePath");
                if(!appId.isBlank() || !page.isBlank()) {
                    if(appId.isBlank() || page.isBlank()) throw skip("小程序跳转 AppID 或页面路径不完整");
                    payload.put("miniprogram",Map.of("appid",appId,"pagepath",convert(page)));
                }
                payload.put("data",parameters(c,true,row.type()==1));
                value.put("type",row.type()==1?"TEMPLATE":"SUBSCRIBE");
                value.put("payloadJsonTemplate",toJson(payload));
            }
            case 3 -> {
                Map<String,Object> payload = switch(text(c,"kefuMsgType")) {
                    case "文本消息" -> Map.of("msgtype","text","text",Map.of("content",convert(require(c,"content"))));
                    case "图文消息" -> Map.of("msgtype","news","news",Map.of("articles",List.of(article(c))));
                    case "图片消息" -> Map.of("msgtype","image","image",Map.of("media_id",convert(require(c,"mediaId"))));
                    case "语音消息" -> Map.of("msgtype","voice","voice",Map.of("media_id",convert(require(c,"mediaId"))));
                    default -> throw skip("客服消息类型需要手动迁移（媒体卡片等复杂格式）");
                };
                value.put("type","CUSTOM");value.put("payloadJsonTemplate",toJson(payload));
            }
            case 4 -> throw skip("客服优先/模板回退组合没有等价 Next 模式，需手动拆分");
            case 17 -> throw skip("统一服务消息含两套微信模板与跳转字段，需要手动重建");
            case 12 -> {
                Map<String,Object> payload = switch(text(c,"cpMsgType")) {
                    case "文本消息" -> Map.of("msgtype","text","text",Map.of("content",convert(require(c,"content"))));
                    case "markdown消息" -> Map.of("msgtype","markdown","markdown",Map.of("content",convert(require(c,"content"))));
                    case "图文消息" -> Map.of("msgtype","news","news",Map.of("articles",List.of(article(c))));
                    case "文本卡片消息" -> Map.of("msgtype","textcard","textcard",Map.of("title",convert(require(c,"title")),"description",convert(require(c,"describe")),"url",convert(require(c,"url")),"btntxt",convert(text(c,"btnTxt"))));
                    default -> throw skip("企业微信复杂小程序通知需手动迁移，未丢弃其字段");
                };
                value.put("type","APP");value.put("payloadJsonTemplate",toJson(payload));
                value.put("enableDuplicateCheck",flag(c,"enableDuplicateCheck"));
                if (c.path("duplicateCheckInterval").isIntegralNumber()) value.put("duplicateCheckInterval",c.path("duplicateCheckInterval").asInt());
                if(flag(c,"enableIdTrans")) throw skip("企业微信 ID 转换设置需手动核对");
            }
            case 14 -> {
                if(!"robot".equals(text(c,"radioType"))) throw skip("钉钉工作通知不是机器人消息，需手动迁移");
                if (account == null) throw skip("未找到对应钉钉机器人账号");
                String type = switch(text(c,"dingMsgType")) {
                    case "文本消息","text" -> "TEXT";
                    case "markdown消息","Markdown消息","markdown" -> "MARKDOWN";
                    case "链接消息","Link消息","link" -> "LINK";
                    case "卡片消息","ActionCard消息","actionCard" -> "ACTION_CARD";
                    default -> throw skip("钉钉机器人消息类型需要手动迁移");
                };
                value.put("type",type);value.put("contentTemplate",convert(require(c,"content")));
                if(type.equals("TEXT")) {value.put("mentionField","mobile");reason += "；仅按有效手机号提醒，不迁移隐式 @全员 行";}
                optional(value,"titleTemplate",convert(text(c,"msgTitle")));
                optional(value,"pictureUrlTemplate",convert(text(c,"picUrl")));
                optional(value,"urlTemplate",convert(text(c,"url")));
                optional(value,"buttonTextTemplate",convert(text(c,"btnTxt")));
                optional(value,"buttonUrlTemplate",convert(text(c,"btnUrl")));
            }
            case 25 -> {
                String type=switch(text(c,"feishuMsgType")) {
                    case "文本消息" -> "TEXT";
                    case "富文本消息" -> "POST";
                    default -> throw skip("飞书卡片/原始 JSON 需手动迁移，避免复制潜在认证字段");
                };
                value.put("type",type); value.put("contentTemplate",convert(require(c,"content")));
                optional(value,"titleTemplate",convert(text(c,"title")));
                switch(text(c,"mentionType")) {
                    case "@所有人" -> value.put("mentionAll",true);
                    case "@数据第1列open_id" -> value.put("mentionField","openId");
                    case "不@任何人","" -> {}
                    default -> throw skip("未知飞书提醒类型，需要手动确认");
                }
            }
            default -> throw skip(unsupported(row.type()));
        }
        return new Mapped(value,Map.of(),reason);
    }

    List<AudienceApplicationService.RecipientInput> audience(ClassicMigrationReader.Row row,
                                                               List<ClassicMigrationReader.Recipient> source) {
        List<AudienceApplicationService.RecipientInput> result = new ArrayList<>();
        Set<String> ids = new java.util.HashSet<>();
        for(var recipient:source) {
            if(recipient.id()<=0 || recipient.id()>Integer.MAX_VALUE || !ids.add(String.valueOf(recipient.id()))) throw skip("受众含无效或重复数据主键，请先修复 Classic 名单");
            JsonNode cols=parse(recipient.json());
            if(!cols.isArray() || cols.isEmpty() || cols.size()>256) throw skip("受众含非数组/超宽数据行，请先修复 Classic 名单");
            Map<String,Object> fields=new LinkedHashMap<>();
            for(int i=0;i<cols.size();i++) {
                JsonNode cell=cols.get(i);
                if(!cell.isValueNode()) throw skip("受众含复杂列对象，请先修复 Classic 名单");
                fields.put("var"+i,cell.isNull()?"":cell.asText());
            }
            String primary=String.valueOf(fields.get("var0"));
            if(primary.isBlank()) throw skip("受众含空首列，需在 Classic 中修复后重试");
            switch(row.type()) {
                case 1,3,4,17,18,19 -> fields.put("openId",primary);
                case 5,27 -> {
                    if(!primary.matches("\\+?[0-9 -]{6,24}")) throw skip("受众含无效手机号，请修复 Classic 名单");
                    fields.put("phoneNumber",primary);
                }
                case 20,10 -> {
                    if(!primary.matches("\\+[1-9][0-9]{5,14}")) throw skip("新渠道受众需要显式 E.164 手机号，不自动补国家码");
                    fields.put("phoneNumber",primary);
                }
                case 23 -> {
                    if(!primary.matches("1[0-9]{10}")) throw skip("极光短信要求国内 11 位手机号");
                    fields.put("phoneNumber",primary);
                }
                case 24 -> {
                    if(!primary.matches("[A-Za-z0-9_-]{1,128}")) throw skip("极光 registration_id 格式无效");
                    fields.put("registrationId",primary);
                }
                case 11 -> {
                    if(!primary.matches("[^\\s,;<>@]+@[^\\s,;<>@]+\\.[^\\s,;<>@]+")) throw skip("受众含无效邮件地址，请修复 Classic 名单");
                    fields.put("email",primary);
                }
                case 12 -> {
                    if("@all".equalsIgnoreCase(primary)) throw skip("企业微信全员名单需手动确认，不自动迁移");
                    fields.put("userId",primary);
                }
                case 25 -> { if(primary.matches("(?:ou_|on_|oc_).+")) fields.put("openId",primary); }
                case 14 -> { if(primary.matches("\\+?[0-9]{5,20}")) fields.put("mobile",primary); }
                default -> throw skip(unsupported(row.type()));
            }
            result.add(new AudienceApplicationService.RecipientInput("classic_"+recipient.id(),fields));
        }
        return List.copyOf(result);
    }

    private static Map<String,Object> article(JsonNode c) {
        return Map.of("title",convert(require(c,"title")),"description",convert(text(c,"describe")),
                "url",convert(require(c,"url")),"picurl",convert(text(c,"imgUrl")));
    }

    private static Map<String,Object> parameters(JsonNode c, boolean wrap, boolean colors) {
        JsonNode array=c.path("templateDataList");
        if(array.isMissingNode() || array.isNull()) return Map.of();
        if(!array.isArray()) throw skip("模板参数不是合法数组");
        Map<String,Object> result=new LinkedHashMap<>();
        for(JsonNode data:array) {
            String name=require(data,"name");
            if(result.containsKey(name)) throw skip("模板含重复参数名");
            if(name.contains("{{") || name.contains("$")) throw skip("动态模板参数名需要手动确认");
            String content=convert(text(data,"value"));
            if(wrap) {
                Map<String,Object> nested=new LinkedHashMap<>();nested.put("value",content);
                if(colors) optional(nested,"color",text(data,"color"));
                result.put(name,nested);
            } else result.put(name,content);
        }
        return result;
    }

    private static String convert(String source) {
        // Refuse complex Velocity directives, method calls or existing Next placeholders rather than silently change behavior.
        if(source.contains("\\$") || source.contains("##") || source.contains("#*") || source.contains("#[["))
            throw skip("模板包含 Velocity 转义或注释，需要手动转换");
        var matcher=SIMPLE_VARIABLE.matcher(source);
        if(COMPLEX_VELOCITY.matcher(matcher.replaceAll("")).find()) throw skip("模板含复杂 Velocity 表达式或预存 {{变量}}，需要手动转换");
        matcher.reset(); StringBuilder converted=new StringBuilder();
        while(matcher.find()) {
            String token=matcher.group(1)==null?matcher.group(2):matcher.group(1);
            if(matcher.end()<source.length() && (source.charAt(matcher.end())=='[' ||source.charAt(matcher.end())=='('
                    || source.charAt(matcher.end())=='.' && matcher.end()+1<source.length()
                    && (Character.isLetter(source.charAt(matcher.end()+1)) || source.charAt(matcher.end()+1)=='_')))
                throw skip("模板包含 Velocity 属性/方法访问，需要手动转换");
            matcher.appendReplacement(converted,java.util.regex.Matcher.quoteReplacement("{{"+token+"}}"));
        }
        matcher.appendTail(converted);return converted.toString();
    }

    private static void validateWebhook(String hook,String... hosts) {
        try {
            URI uri=URI.create(hook);
            if(!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost()==null || uri.getUserInfo()!=null
                    || uri.getPort()!=-1 && uri.getPort()!=443 || !List.of(hosts).contains(uri.getHost().toLowerCase(java.util.Locale.ROOT)))
                throw skip("机器人 Webhook 不是官方 HTTPS 地址，需手动核对");
        } catch(IllegalArgumentException bad) { throw skip("机器人 Webhook 地址无效，需手动核对"); }
    }

    private static void secret(Map<String,Object> value,Map<SecretRef,String> secrets,String key,String plaintext) {
        var ref = new SecretRef("classic-migration",UUID.randomUUID().toString(),"v1");
        secrets.put(ref,plaintext);value.put(key,Map.of("namespace",ref.namespace(),"name",ref.name(),"version",ref.version()));
    }
    private static void optional(Map<String,Object> value,String key,String text) { if(!text.isBlank()) value.put(key,text); }
    private static String text(JsonNode node,String field) { JsonNode v=node.path(field); return v.isValueNode()&&!v.isNull()?v.asText():""; }
    private static boolean flag(JsonNode node,String field) { return node.path(field).asBoolean(false); }
    private static String require(JsonNode node,String field) { String v=text(node,field); if(v.isBlank()) throw skip("缺少必填字段："+field);return v; }
    private JsonNode object(String data) { var value=parse(data);if(!value.isObject()) throw skip("Classic 配置/消息不是有效 JSON 对象");return value; }
    private JsonNode parse(String data) {
        try { if(data==null || data.length()>512*1024) throw skip("JSON 字段为空或超过 512 KiB"); JsonNode node=json.readTree(data);if(node==null)throw skip("Classic JSON 为空");return node; }
        catch(com.fasterxml.jackson.core.JsonProcessingException bad) { throw skip("Classic JSON 格式非法"); }
    }
    private String toJson(Object data) { try { return json.writeValueAsString(data); } catch(com.fasterxml.jackson.core.JsonProcessingException bad) { throw skip("模板 JSON 转换失败"); } }
    static Skip skip(String reason) { return new Skip(reason); }
    static final class Skip extends RuntimeException { Skip(String reason) { super(reason); } }
    record Mapped(Map<String,Object> value,Map<SecretRef,String> secrets,String reason) {
        @Override public String toString() { return "ClassicMapped[redacted]"; }
    }
}
