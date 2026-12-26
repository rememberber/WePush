package com.fangxuele.wepush.next.provider.standard;

import com.fasterxml.jackson.databind.JsonNode;
import com.fangxuele.wepush.next.core.api.*;
import com.fangxuele.wepush.next.provider.spi.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;

import static com.fangxuele.wepush.next.provider.standard.StandardProviderSupport.*;

/** Single-recipient API submissions. Acceptance does not imply end-device delivery. */
abstract class CloudMessageProviderFactory implements ProviderFactory {
    enum Vendor {
        TENCENT("wepush.sms.tencent", "Tencent Cloud SMS", "tencent-sms", "https://sms.tencentcloudapi.com/"),
        HUAWEI("wepush.sms.huawei", "Huawei Cloud SMS", "huawei-sms", "https://smsapi.cn-north-4.myhuaweicloud.com/sms/batchSendSms/v1"),
        JPUSH("wepush.push.jiguang", "Jiguang Push", "jpush", "https://api.jpush.cn/v3/push"),
        JSMS("wepush.sms.jiguang", "Jiguang SMS", "jsms", "https://api.sms.jpush.cn/v1/messages");
        final String id, name, slug, endpoint;
        Vendor(String id, String name, String slug, String endpoint) {
            this.id=id; this.name=name; this.slug=slug; this.endpoint=endpoint;
        }
    }
    private final Vendor vendor;
    private final URI override;
    private final ProviderDescriptor descriptor;
    CloudMessageProviderFactory(Vendor vendor, URI override) {
        this.vendor=vendor;
        if (override != null && !("http".equals(override.getScheme()) && "127.0.0.1".equals(override.getHost())
                && override.getUserInfo()==null && override.getRawQuery()==null && override.getFragment()==null))
            throw new IllegalArgumentException("Only loopback endpoint fixtures are supported");
        this.override=override;
        descriptor=new ProviderDescriptor(vendor.id,vendor.name,"0.1.0",1,
                Set.of(ProviderDescriptor.Capability.DRY_RUN),ProviderDescriptor.ThreadSafetyMode.THREAD_SAFE,10,
                Duration.ofSeconds(30),schema(getClass(),vendor.id,vendor.slug,"account"),
                schema(getClass(),vendor.id,vendor.slug,"message"),schema(getClass(),vendor.id,vendor.slug,"recipient"));
    }
    @Override public ProviderDescriptor descriptor(){ return descriptor; }
    private static String field(JsonNode node,String key,String pattern) {
        String value=requiredText(node,key);
        if(!value.matches(pattern)) throw invalid(key,"INVALID_FIELD",key+" has invalid format");
        return value;
    }
    private static String bounded(JsonNode node,String key,String fallback,int max) {
        String value=optionalText(node,key,fallback);
        if(value.length()>max) throw invalid(key,"FIELD_TOO_LONG",key+" exceeds size limit");
        return value;
    }
    private record Account(String key, SecretRef secret, String app, String region, Duration timeout, URI endpoint) {}
    private Account account(ConfigDocument document) {
        JsonNode node=object(document,vendor.name+" account");
        String key=field(node,vendor==Vendor.TENCENT?"secretId":"appKey","[A-Za-z0-9_-]{1,128}");
        SecretRef secret=requiredSecret(node,vendor==Vendor.TENCENT?"secretKey":vendor==Vendor.HUAWEI?"appSecret":"masterSecret");
        String app=vendor==Vendor.TENCENT?field(node,"sdkAppId","[0-9]{1,32}"):"";
        String region=vendor==Vendor.TENCENT?optionalText(node,"region","ap-guangzhou"):vendor==Vendor.HUAWEI?optionalText(node,"region","cn-north-4"):"";
        if(vendor==Vendor.TENCENT && !region.matches("ap-[a-z0-9-]{1,32}")) throw invalid("region","INVALID_REGION","Invalid region");
        if(vendor==Vendor.HUAWEI && !Set.of("cn-north-4","ap-southeast-1").contains(region)) throw invalid("region","INVALID_REGION","Unsupported Huawei region");
        URI endpoint=URI.create(vendor==Vendor.HUAWEI?"https://smsapi."+region+".myhuaweicloud.com/sms/batchSendSms/v1":vendor.endpoint);
        return new Account(key,secret,app,region,duration(node,"connectTimeout",Duration.ofSeconds(10),Duration.ofSeconds(30)),override==null?endpoint:override);
    }
    private JsonNode message(ConfigDocument document) {
        JsonNode node=object(document,vendor.name+" message");
        if(vendor==Vendor.JPUSH) {
            if(requiredText(node,"alert").length()>3000) throw invalid("alert","FIELD_TOO_LONG","Alert too long");
            String platform=optionalText(node,"platform","all");
            if(!Set.of("all","android","ios").contains(platform)) throw invalid("platform","INVALID_PLATFORM","Unsupported platform");
            optionalBoolean(node,"apnsProduction",false);
            integer(node,"timeToLive",86400,0,864000);
        } else {
            field(node,"templateId",vendor==Vendor.HUAWEI?"[A-Za-z0-9_-]{1,64}":"[0-9]{1,10}");
            if(vendor==Vendor.JSMS) {
                long id=Long.parseLong(requiredText(node,"templateId"));
                if(id<1 || id>Integer.MAX_VALUE) throw invalid("templateId","INVALID_TEMPLATE","Invalid template ID");
                String sign=bounded(node,"signId","",10);
                if(!sign.isEmpty() && (!sign.matches("[0-9]{1,10}") || Long.parseLong(sign)<1 || Long.parseLong(sign)>Integer.MAX_VALUE))
                    throw invalid("signId","INVALID_SIGN","Invalid signature ID");
            }
            if(vendor==Vendor.HUAWEI) field(node,"sender","[A-Za-z0-9+_-]{1,32}");
            bounded(node,"signName","",100);
            String template=bounded(node,"templateParamJsonTemplate",vendor==Vendor.JSMS?"{}":"[]",10000);
            try { validateParams(JSON.readTree(template.replaceAll("\\{\\{[^}]+}}","variable"))); }
            catch(ProviderConfigException e){throw e;} catch(Exception e){throw invalid("templateParamJsonTemplate","INVALID_JSON","Invalid JSON parameter template");}
        }
        return node;
    }
    private void validateParams(JsonNode params) {
        if(params==null || !(vendor==Vendor.JSMS?params.isObject():params.isArray()) || params.size()>100)
            throw invalid("templateParamJsonTemplate","INVALID_PARAMS","Expected bounded JSON string parameters");
        for(JsonNode item:params) if(!item.isTextual() || item.textValue().length()>1000)
            throw invalid("templateParamJsonTemplate","INVALID_PARAMS","Template parameters must be strings");
    }
    @Override public ValidationResult validateAccount(ConfigDocument document){return validation(()->account(document));}
    @Override public ValidationResult validateMessage(ConfigDocument document){return validation(()->message(document));}
    @Override public ConnectionTestResult testConnection(ConfigDocument document, SecretResolver secrets, Duration timeout){
        Instant begin=Instant.now();
        try {
            Account acc=account(document);
            AbstractBotProviderFactory.resolve(secrets,acc.secret);
            // No SMS or push is issued. This verifies possession of a configured secret only.
            return new ConnectionTestResult(true,"CREDENTIAL_PRESENT","Secret resolved; vendor authentication requires a real API submission",Duration.between(begin,Instant.now()));
        } catch(Exception e){return new ConnectionTestResult(false,"CONNECTION_TEST_FAILED","Credential validation failed",Duration.between(begin,Instant.now()));}
    }
    @Override public ProviderSession open(ProviderOpenContext context){
        Account acc=account(context.spec().accountConfig()); JsonNode msg=message(context.spec().messageConfig());
        return new Session(acc,msg,context);
    }
    private final class Session implements ProviderSession {
        final Account acc; final JsonNode msg; final ProviderOpenContext ctx; final HttpClient client;
        Session(Account acc, JsonNode msg, ProviderOpenContext ctx){
            this.acc=acc;this.msg=msg;this.ctx=ctx;
            client=HttpClient.newBuilder().connectTimeout(acc.timeout).followRedirects(HttpClient.Redirect.NEVER).build();
        }
        @Override public ProviderResult send(ProviderSendRequest request,CancellationToken cancel){
            if(cancel.cancelled()) return fail("CANCELLED",ErrorCategory.CANCELLED);
            if(!request.deadline().isAfter(ctx.clock().now())) return fail("ITEM_TIMEOUT",ErrorCategory.TIMEOUT);
            boolean submitted=false;
            try {
                String recipient=recipientText(request.recipient(),vendor==Vendor.JPUSH?"registrationId":"phoneNumber",true);
                if(vendor==Vendor.JPUSH ? !recipient.matches("[A-Za-z0-9_-]{1,128}") :
                        !(vendor==Vendor.JSMS?recipient.matches("1[0-9]{10}"):recipient.matches("\\+[1-9][0-9]{5,14}")))
                    throw invalid("recipient","INVALID_RECIPIENT","Invalid recipient format");
                String payload=payload(recipient,request.recipient());
                if(payload.getBytes(StandardCharsets.UTF_8).length>16384) return fail("PAYLOAD_TOO_LARGE",ErrorCategory.INVALID_REQUEST);
                if(ctx.spec().dryRun()) return ProviderResult.success("DRY_RUN","");
                String secret=AbstractBotProviderFactory.resolve(ctx.secretResolver(),acc.secret);
                Duration timeout=Duration.between(ctx.clock().now(),request.deadline());
                if(timeout.isZero()||timeout.isNegative()) return fail("ITEM_TIMEOUT",ErrorCategory.TIMEOUT);
                if(cancel.cancelled()) return fail("CANCELLED",ErrorCategory.CANCELLED);
                HttpRequest.Builder builder=HttpRequest.newBuilder(acc.endpoint).timeout(timeout.compareTo(Duration.ofSeconds(30))>0?Duration.ofSeconds(30):timeout);
                authorize(builder,payload,secret,ctx.clock().now(),acc);
                HttpRequest httpRequest=builder.POST(HttpRequest.BodyPublishers.ofString(payload)).build();
                submitted=true;
                HttpResponse<byte[]> response=client.send(httpRequest,HttpResponse.BodyHandlers.limiting(HttpResponse.BodyHandlers.ofByteArray(),65536));
                return classify(response.statusCode(),response.body());
            }catch(ProviderConfigException e){return fail(e.code(),e.path().startsWith("recipient")?ErrorCategory.RECIPIENT_INVALID:ErrorCategory.INVALID_REQUEST);}
            catch(InterruptedException e){Thread.currentThread().interrupt(); return submitted?unknown("INTERRUPTED",ErrorCategory.CANCELLED):fail("CANCELLED",ErrorCategory.CANCELLED);}
            catch(HttpTimeoutException e){return unknown("TIMEOUT",ErrorCategory.TIMEOUT);}
            catch(Exception e){return submitted?unknown("SUBMISSION_UNKNOWN",ErrorCategory.UNKNOWN):fail("CONFIGURATION_OR_CREDENTIAL_ERROR",ErrorCategory.INVALID_REQUEST);}
        }
        String payload(String recipient,RecipientRecord row) throws Exception {
            var result=JSON.createObjectNode();
            if(vendor==Vendor.JPUSH){
                String alert=renderText(requiredText(msg,"alert"),row);
                if(alert.isBlank()||utf8(alert).length>3000) throw invalid("alert","INVALID_ALERT","Rendered alert is empty or too long");
                String platform=optionalText(msg,"platform","all");
                if(platform.equals("all"))result.putArray("platform").add("android").add("ios");else result.putArray("platform").add(platform);
                result.putObject("audience").putArray("registration_id").add(recipient);
                result.putObject("notification").put("alert",alert);
                var options=result.putObject("options");options.put("apns_production",optionalBoolean(msg,"apnsProduction",false));
                options.put("time_to_live",integer(msg,"timeToLive",86400,0,864000));
            }else{
                JsonNode params=JSON.readTree(renderJson(optionalText(msg,"templateParamJsonTemplate",vendor==Vendor.JSMS?"{}":"[]"),row));validateParams(params);
                String template=requiredText(msg,"templateId");
                String sign=optionalText(msg,"signName","");
                if(vendor==Vendor.TENCENT){
                    result.putArray("PhoneNumberSet").add(recipient);result.put("SmsSdkAppId",acc.app);
                    result.put("TemplateId",template);result.set("TemplateParamSet",params);
                    if(!sign.isBlank())result.put("SignName",sign);
                } else if(vendor==Vendor.HUAWEI){
                    Map<String,String> form=new TreeMap<>(Map.of("from",requiredText(msg,"sender"),"to",recipient,"templateId",template,"templateParas",params.isEmpty()?"":params.toString()));
                    if(!sign.isBlank())form.put("signature",sign);
                    return form.entrySet().stream().map(e->URLEncoder.encode(e.getKey(),StandardCharsets.UTF_8)+"="+URLEncoder.encode(e.getValue(),StandardCharsets.UTF_8)).collect(java.util.stream.Collectors.joining("&"));
                }else{
                    result.put("mobile",recipient);result.put("temp_id",Integer.parseInt(template));result.set("temp_para",params);
                    String signId=optionalText(msg,"signId","");if(!signId.isEmpty())result.put("sign_id",Integer.parseInt(signId));
                }
            }
            return result.toString();
        }
        @Override public void close(){client.close();}
    }
    private void authorize(HttpRequest.Builder builder,String payload,String secret,Instant time,Account acc) throws Exception {
        if(vendor==Vendor.TENCENT){
            builder.header("Content-Type","application/json; charset=utf-8").header("X-TC-Action","SendSms")
                .header("X-TC-Version","2021-01-11").header("X-TC-Region",acc.region)
                .header("X-TC-Timestamp",Long.toString(time.getEpochSecond()))
                .header("Authorization",tencentSignature(acc.key,secret,payload,time));
        } else if(vendor==Vendor.HUAWEI){
            builder.header("Content-Type","application/x-www-form-urlencoded")
                    .header("Authorization","WSSE realm=\"SDP\",profile=\"UsernameToken\",type=\"Appkey\"")
                    .header("X-WSSE",huaweiWsse(acc.key,secret,UUID.randomUUID().toString().replace("-",""),time));
        } else builder.header("Content-Type","application/json").header("Authorization","Basic "+Base64.getEncoder().encodeToString(utf8(acc.key+":"+secret)));
    }
    static String tencentSignature(String key,String secret,String payload,Instant time) throws Exception {
        String date=time.atZone(ZoneOffset.UTC).toLocalDate().toString();
        String scope=date+"/sms/tc3_request";
        String canonical="POST\n/\n\ncontent-type:application/json; charset=utf-8\nhost:sms.tencentcloudapi.com\n\ncontent-type;host\n"+sha(payload);
        String signed="TC3-HMAC-SHA256\n"+time.getEpochSecond()+"\n"+scope+"\n"+sha(canonical);
        byte[] k=hmac(utf8("TC3"+secret),date);
        return "TC3-HMAC-SHA256 Credential="+key+"/"+scope+", SignedHeaders=content-type;host, Signature="+HexFormat.of().formatHex(hmac(hmac(hmac(k,"sms"),"tc3_request"),signed));
    }
    static String huaweiWsse(String key,String secret,String nonce,Instant time) throws Exception {
        String created=time.truncatedTo(ChronoUnit.SECONDS).toString();
        String digest=Base64.getEncoder().encodeToString(utf8(sha(nonce+created+secret)));
        return "UsernameToken Username=\""+key+"\",PasswordDigest=\""+digest+"\",Nonce=\""+nonce+"\",Created=\""+created+"\"";
    }
    private static String sha(String value)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(utf8(value)));}
    private static byte[] hmac(byte[] key,String value)throws Exception {Mac mac=Mac.getInstance("HmacSHA256");mac.init(new SecretKeySpec(key,"HmacSHA256"));return mac.doFinal(utf8(value));}
    private ProviderResult classify(int status,byte[] bytes)throws Exception {
        if(status==401)return fail("HTTP_401",ErrorCategory.AUTHENTICATION);
        if(status==403)return fail("HTTP_403",ErrorCategory.AUTHORIZATION);
        if(status==429)return fail("HTTP_429",ErrorCategory.RATE_LIMITED);
        if(status>=500||status<200||(status>=300&&status!=400))return unknown("HTTP_"+status,ErrorCategory.UNKNOWN);
        JsonNode body=JSON.readTree(bytes);
        if(body==null||!body.isObject())return unknown("INVALID_RESPONSE",ErrorCategory.UNKNOWN);
        String id="",code="";
        switch(vendor){
            case TENCENT -> {
                JsonNode response=body.path("Response");
                if(response.has("Error")) return rejection(response.path("Error").path("Code").asText(""));
                JsonNode rows=response.path("SendStatusSet");if(!rows.isArray()||rows.size()!=1)return unknown("INVALID_RESPONSE",ErrorCategory.UNKNOWN);
                code=rows.get(0).path("Code").asText("");id=rows.get(0).path("SerialNo").asText("");
                if(!code.equals("Ok"))return rejection(code);
            }
            case HUAWEI -> {
                code=body.path("code").asText("");if(!code.equals("000000"))return rejection(code);
                JsonNode rows=body.path("result");if(!rows.isArray()||rows.size()!=1)return unknown("INVALID_RESPONSE",ErrorCategory.UNKNOWN);
                code=rows.get(0).path("status").asText("");id=rows.get(0).path("smsMsgId").asText("");
                if(!code.equals("000000"))return rejection(code);
            }
            case JPUSH, JSMS -> {
                if(body.has("error"))return rejection(body.path("error").path("code").asText(""));
                id=body.path("msg_id").asText("");
            }
        }
        if(status==400)return unknown("CONTRADICTORY_RESPONSE",ErrorCategory.UNKNOWN);
        if(!id.matches("[A-Za-z0-9_:-]{1,256}"))return unknown("INVALID_RESPONSE",ErrorCategory.UNKNOWN);
        return new ProviderResult(ItemState.SUCCEEDED,vendor.name()+"_ACCEPTED",ErrorCategory.NONE,false,null,
                "Vendor accepted submission; delivery not verified",id,Map.of("receiptReference",id));
    }
    private ProviderResult rejection(String code){
        if(code.isBlank())return unknown("INVALID_RESPONSE",ErrorCategory.UNKNOWN);
        // Never include arbitrary remote error text or values, which may contain secrets or recipients.
        String normalized=code.toUpperCase(Locale.ROOT);
        ErrorCategory category=normalized.contains("AUTH")||normalized.contains("SIGNATURE")?ErrorCategory.AUTHENTICATION:
            normalized.contains("LIMIT")||normalized.contains("THROTTL")?ErrorCategory.RATE_LIMITED:
            normalized.contains("PHONE")||normalized.contains("MOBILE")?ErrorCategory.RECIPIENT_INVALID:
            ErrorCategory.PERMANENT_REMOTE;
        if(normalized.contains("INTERNAL")||normalized.contains("TIMEOUT")||normalized.equals("E000000")
                || (vendor==Vendor.JPUSH && Set.of("1000","1030").contains(normalized)))
            return unknown("REMOTE_OUTCOME_UNKNOWN",ErrorCategory.UNKNOWN);
        if (vendor==Vendor.JPUSH) {
            if(Set.of("1004","1008").contains(code)) category=ErrorCategory.AUTHENTICATION;
            else if(Set.of("1012","2002","2008").contains(code)) category=ErrorCategory.RATE_LIMITED;
            else if(code.equals("1011")) category=ErrorCategory.RECIPIENT_INVALID;
            else if(Set.of("2003","2004","2006","2007").contains(code)) category=ErrorCategory.AUTHORIZATION;
        }
        if(vendor==Vendor.HUAWEI && code.matches("E00010[1-5]")) category=ErrorCategory.AUTHENTICATION;
        if(vendor==Vendor.HUAWEI && Set.of("E000623","E000630").contains(code)) category=ErrorCategory.RATE_LIMITED;
        return fail("VENDOR_REJECTED",category);
    }
    private static ProviderResult fail(String code,ErrorCategory category){return ProviderResult.failure(code,category,false,"Submission not completed");}
    private static ProviderResult unknown(String code,ErrorCategory category){return new ProviderResult(ItemState.UNKNOWN,code,category,false,null,"Submission outcome unknown; do not automatically resend","",Map.of());}
}
