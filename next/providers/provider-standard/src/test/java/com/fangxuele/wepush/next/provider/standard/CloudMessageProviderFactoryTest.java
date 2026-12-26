package com.fangxuele.wepush.next.provider.standard;

import com.fangxuele.wepush.next.core.api.*;
import com.fangxuele.wepush.next.provider.spi.*;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

class CloudMessageProviderFactoryTest {
    private static final String SECRET="{\"namespace\":\"test\",\"name\":\"key\",\"version\":\"v1\"}";
    private record Fixture(String account,String message,String field,String recipient,String response) {}
    private static Fixture fixture(CloudMessageProviderFactory.Vendor vendor) {
        return switch(vendor) {
            case TENCENT -> new Fixture("{\"secretId\":\"test-id\",\"secretKey\":"+SECRET+",\"sdkAppId\":\"123\"}",
                "{\"templateId\":\"123\",\"signName\":\"Test\",\"templateParamJsonTemplate\":\"[\\\"{{name}}\\\"]\"}","phoneNumber","+8613800138000",
                "{\"Response\":{\"RequestId\":\"request-id\",\"SendStatusSet\":[{\"Code\":\"Ok\",\"SerialNo\":\"msg-1\"}]}}");
            case HUAWEI -> new Fixture("{\"appKey\":\"test-id\",\"appSecret\":"+SECRET+"}",
                "{\"templateId\":\"abc\",\"sender\":\"1069\",\"templateParamJsonTemplate\":\"[\\\"{{name}}\\\"]\"}","phoneNumber","+8613800138000",
                "{\"code\":\"000000\",\"result\":[{\"status\":\"000000\",\"smsMsgId\":\"msg-1\"}]}");
            case JPUSH -> new Fixture("{\"appKey\":\"test-id\",\"masterSecret\":"+SECRET+"}",
                "{\"alert\":\"Hello {{name}}\",\"platform\":\"ios\"}","registrationId","test-123","{\"msg_id\":\"msg-1\"}");
            case JSMS -> new Fixture("{\"appKey\":\"test-id\",\"masterSecret\":"+SECRET+"}",
                "{\"templateId\":\"123\",\"signId\":\"456\",\"templateParamJsonTemplate\":\"{\\\"name\\\":\\\"{{name}}\\\"}\"}","phoneNumber","13800138000","{\"msg_id\":\"msg-1\"}");
        };
    }
    private static CloudMessageProviderFactory factory(CloudMessageProviderFactory.Vendor v, URI endpoint) {
        return switch(v) {
            case TENCENT->new TencentSmsProviderFactory(endpoint);case HUAWEI->new HuaweiSmsProviderFactory(endpoint);
            case JPUSH->new JPushProviderFactory(endpoint);case JSMS->new JsmsProviderFactory(endpoint);
        };
    }
    private static ConfigDocument doc(String type,String value){return new ConfigDocument(type,"1",value.getBytes(StandardCharsets.UTF_8));}
    private static ProviderResult send(CloudMessageProviderFactory factory,Fixture f,boolean dry,SecretResolver resolver) throws Exception {
        ConfigDocument account=doc("account",f.account),message=doc("message",f.message);
        RunExecutionSpec spec=new RunExecutionSpec("run",new ProviderRef(factory.descriptor().providerId(),"0.1.0"),
                account,message,ExecutionPolicies.defaults(),Map.of(),dry,Instant.now());
        try(ProviderSession session=factory.open(new ProviderOpenContext(spec,resolver,ExecutionClock.system()))) {
            return session.send(new ProviderSendRequest("run","item",1,new RecipientRecord("item",0,Map.of(
                    f.field,new RecipientValue.TextValue(f.recipient),"name",new RecipientValue.TextValue("Alice"))),
                    message,"key",Instant.now().plusSeconds(5)),()->false);
        }
    }
    @Test void officialSignaturesIndependentVectors() throws Exception {
        Instant time=Instant.parse("2026-01-01T00:00:00Z");
        assertEquals("TC3-HMAC-SHA256 Credential=test-id/2026-01-01/sms/tc3_request, SignedHeaders=content-type;host, Signature=c5c06acb13fe113ec8eb7b2bd77d314991466b9413b526fa95e7698e103dbd0f",
                CloudMessageProviderFactory.tencentSignature("test-id","test-secret","{}",time));
        assertEquals("UsernameToken Username=\"test-id\",PasswordDigest=\"NjU0NDk2OWVmMDlhNjA3NmU4MjQ1NmM5YThkZTc3Y2FiOWZkNmRiMTY3NzY1MTMwNjU5NGFmM2FkZTY4MjE2MQ==\",Nonce=\"abc\",Created=\"2026-01-01T00:00:00Z\"",
                CloudMessageProviderFactory.huaweiWsse("test-id","test-secret","abc",time));
    }
    @Test void authenticatesAndRendersSingleRecipientForAllVendors() throws Exception {
        for(var vendor:CloudMessageProviderFactory.Vendor.values()){
            Fixture f=fixture(vendor);
            AtomicReference<String> payload=new AtomicReference<>(),auth=new AtomicReference<>(),wsse=new AtomicReference<>();
            HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
            server.createContext("/",exchange->{
                payload.set(new String(exchange.getRequestBody().readAllBytes(),StandardCharsets.UTF_8));
                auth.set(exchange.getRequestHeaders().getFirst("Authorization"));wsse.set(exchange.getRequestHeaders().getFirst("X-WSSE"));
                byte[] bytes=f.response.getBytes(StandardCharsets.UTF_8);exchange.sendResponseHeaders(200,bytes.length);exchange.getResponseBody().write(bytes);exchange.close();
            });
            server.start();
            try {
                ProviderResult result=send(factory(vendor,URI.create("http://127.0.0.1:"+server.getAddress().getPort()+"/")),f,false,ref->InMemorySecretValue.of("test-secret"));
                assertEquals(ItemState.SUCCEEDED,result.outcome(),vendor.name());
                assertEquals("msg-1",result.metadata().get("receiptReference"));assertFalse(result.metadata().containsKey("deliveryStatus"));
                assertTrue(payload.get().contains("Alice"));
                assertFalse(payload.get().contains("test-secret"));
                switch(vendor) {
                    case TENCENT -> {assertTrue(auth.get().startsWith("TC3-HMAC-SHA256 Credential=test-id/"));assertTrue(payload.get().contains("\"PhoneNumberSet\":[\"+8613800138000\"]"));}
                    case HUAWEI -> {assertTrue(auth.get().startsWith("WSSE"));assertTrue(wsse.get().contains("PasswordDigest="));assertTrue(payload.get().contains("to=%2B8613800138000"));}
                    case JPUSH -> {assertEquals("Basic dGVzdC1pZDp0ZXN0LXNlY3JldA==",auth.get());assertTrue(payload.get().contains("\"registration_id\":[\"test-123\"]"));assertFalse(payload.get().contains("\"audience\":\"all\""));}
                    case JSMS -> {assertEquals("Basic dGVzdC1pZDp0ZXN0LXNlY3JldA==",auth.get());assertTrue(payload.get().contains("\"temp_id\":123"));assertTrue(payload.get().contains("\"sign_id\":456"));}
                }
            }finally{server.stop(0);}
        }
    }
    @Test void dryRunNeverResolvesSecretAndRejectsInvalidRecipients() throws Exception {
        for(var vendor:CloudMessageProviderFactory.Vendor.values()){
            Fixture f=fixture(vendor);var p=factory(vendor,null);
            assertTrue(p.validateAccount(doc("account",f.account)).validResult());
            assertTrue(p.validateMessage(doc("message",f.message)).validResult());
            assertEquals("DRY_RUN",send(p,f,true,ref->{throw new AssertionError("secret resolved");}).code());
            Fixture invalid=new Fixture(f.account,f.message,f.field,"bad recipient",f.response);
            assertEquals(ErrorCategory.RECIPIENT_INVALID,send(p,invalid,true,ref->{throw new AssertionError("secret resolved");}).category());
            assertThrows(IllegalArgumentException.class,()->factory(vendor,URI.create("https://untrusted.invalid/")));
        }
    }
    @Test void rejectsBodyErrorsNoRedirectAndAmbiguityNeverRetries() throws Exception {
        for(var vendor:CloudMessageProviderFactory.Vendor.values()){
            Fixture f=fixture(vendor);
            for(int status:List.of(200,302,400,429,503)){
                HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
                server.createContext("/",exchange->{
                    exchange.getResponseHeaders().add("Location","https://untrusted.invalid/");
                    String error=switch(vendor){case TENCENT->"{\"Response\":{\"Error\":{\"Code\":\"AuthFailure\",\"Message\":\"test-secret\"}}}";case HUAWEI->"{\"code\":\"E200028\"}";case JPUSH,JSMS->"{\"error\":{\"code\":1003,\"message\":\"test-secret\"}}";};
                    byte[] bytes=error.getBytes(StandardCharsets.UTF_8);exchange.sendResponseHeaders(status,bytes.length);exchange.getResponseBody().write(bytes);exchange.close();
                });server.start();try{
                    var result=send(factory(vendor,URI.create("http://127.0.0.1:"+server.getAddress().getPort()+"/")),f,false,ref->InMemorySecretValue.of("test-secret"));
                    assertNotEquals(ItemState.SUCCEEDED,result.outcome());assertFalse(result.retryable());
                    assertFalse(result.toString().contains("test-secret"));
                    if(status==503||status==302)assertEquals(ItemState.UNKNOWN,result.outcome());
                }finally{server.stop(0);}
            }
        }
    }
}
