package com.fangxuele.tool.push.logic.msgsender;

import com.fangxuele.tool.push.util.OkHttpRequestUtil;
import com.sun.net.httpserver.HttpServer;
import okhttp3.*;
import org.junit.After;
import org.junit.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public class ProviderDeliverySafetyTest {
    @After public void resetGate() {
        ProviderTrafficController.resetAll();
        System.clearProperty("wepush.http.maxQueueWaitMillis");
    }

    @Test public void dryRunNicknameLookupStaysOfflineAndScopeIsRestored() {
        var context = new org.apache.velocity.VelocityContext();
        context.put("var0","synthetic-open-id");
        java.util.concurrent.atomic.AtomicInteger remoteCalls=new java.util.concurrent.atomic.AtomicInteger();
        var service=(me.chanjar.weixin.mp.api.WxMpService) java.lang.reflect.Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class[]{me.chanjar.weixin.mp.api.WxMpService.class},
                (proxy, method, args) -> { remoteCalls.incrementAndGet(); throw new AssertionError("offline lookup"); });
        try(var ignored=com.fangxuele.tool.push.util.TemplateUtil.scope(true,service)){
            assertEquals("示例用户",com.fangxuele.tool.push.util.TemplateUtil.evaluate("$NICK_NAME",context));
        }
        assertEquals("示例用户",com.fangxuele.tool.push.util.TemplateUtil.evaluate("$NICK_NAME",context));
        assertEquals(0,remoteCalls.get());
    }

    @Test public void preservesAcceptanceSimulationDefiniteRefusalAndUnknown() {
        SendResult result = new SendResult();
        assertTrue(result.isSafeToRetry());
        result.markDispatched();
        result.failure(new IOException("secret token must not appear"));
        assertTrue(result.isUnknown());
        assertFalse(result.isSafeToRetry());
        assertFalse(result.getInfo().contains("secret"));
        result.setHttpStatus(200);
        result.responseFailure(true);
        assertEquals(SendResult.Outcome.REJECTED,result.getOutcome());
        assertTrue(result.isSafeToRetry());
        result.setHttpStatus(503);
        result.responseFailure(true);
        assertEquals(SendResult.Outcome.UNKNOWN,result.getOutcome());
        assertFalse(result.isSafeToRetry());
        result.setSuccess(true);
        assertEquals(SendResult.Outcome.ACCEPTED,result.getOutcome());
        result.simulated();
        assertEquals(SendResult.Outcome.SIMULATED,result.getOutcome());
        assertTrue(result.isSuccess());
        assertFalse(result.isSafeToRetry());
    }

    @Test public void neverReplaysPossibleWriteEvenFor503RetryAfterZeroOrRedirect() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        AtomicInteger retry = new AtomicInteger(), redirected = new AtomicInteger(), first = new AtomicInteger();
        server.createContext("/retry", e -> {
            retry.incrementAndGet();
            e.getRequestBody().readAllBytes();
            e.getResponseHeaders().set("Retry-After","0");
            e.sendResponseHeaders(503,-1);e.close();
        });
        server.createContext("/redirect", e -> {
            first.incrementAndGet();e.getResponseHeaders().set("Location","/target");
            e.sendResponseHeaders(307,-1);e.close();
        });
        server.createContext("/target",e->{redirected.incrementAndGet();e.sendResponseHeaders(200,-1);e.close();});
        server.start();
        try {
            String root="http://127.0.0.1:"+server.getAddress().getPort();
            OkHttpClient client = new OkHttpClient();
            // GET can be side-effecting as well (SMS vendor endpoints).
            try { OkHttpRequestUtil.execute(client,new Request.Builder().url(root+"/retry").get().build()); }
            catch(IOException refused) { assertTrue(refused.getMessage().contains("replay")); }
            assertEquals(1,retry.get());
            var response=OkHttpRequestUtil.execute(client,new Request.Builder().url(root+"/redirect")
                    .post(RequestBody.create("synthetic",MediaType.get("text/plain"))).build());
            assertEquals(307,response.statusCode());assertEquals(1,first.get());assertEquals(0,redirected.get());
        } finally {server.stop(0);}
    }

    @Test public void responseBoundStopsUnboundedBodyAndRetryAfterIsClamped() throws Exception {
        var data=new OkHttpRequestUtil.ResponseData(429,"",Headers.of("Retry-After","9223372036854775807"),Protocol.HTTP_1_1);
        assertEquals(Long.valueOf(OkHttpRequestUtil.MAX_RETRY_AFTER_MILLIS),data.retryAfterMillis());
        var date=new OkHttpRequestUtil.ResponseData(429,"",Headers.of("Retry-After","Sun, 06 Nov 1994 08:49:37 GMT"),Protocol.HTTP_1_1);
        assertEquals(Long.valueOf(0), date.retryAfterMillis());
        HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/",e->{byte[] bytes=new byte[5*1024*1024];e.sendResponseHeaders(200,bytes.length);
            try {e.getResponseBody().write(bytes);} catch(IOException done) { } finally {e.close();}});
        server.start();
        try {
            assertThrows(IOException.class,()->OkHttpRequestUtil.execute(new OkHttpClient(),new Request.Builder()
                    .url("http://127.0.0.1:"+server.getAddress().getPort()).build()));
        } finally {server.stop(0);}
    }

    @Test public void throttlingWaitIsBoundedAndNoUnknownOrMissingBatchOutcomeIsRetryable() {
        System.setProperty("wepush.http.maxQueueWaitMillis","20");
        AtomicInteger calls=new AtomicInteger();
        IMsgSender provider=new IMsgSender(){
            public SendResult send(String[] ignored){calls.incrementAndGet();SendResult r=new SendResult();
                r.markDispatched();r.setHttpStatus(429);r.setRetryAfterMillis(10_000L);r.responseFailure(false);return r;}
            public SendResult asyncSend(String[] row){return send(row);}
        };
        var sender=ProviderTrafficController.limit(provider,99801,99802);
        assertTrue(sender.send(new String[]{"a"}).isUnknown());
        // Updating/deleting account caches cannot silently bypass the same vendor's backoff.
        ProviderTrafficController.invalidate(99801,99802);
        var next=ProviderTrafficController.limit(provider,99801,99802);
        SendResult blocked=next.send(new String[]{"b"});
        assertEquals(SendResult.Outcome.NOT_SENT,blocked.getOutcome());
        assertEquals(1,calls.get());

        IMsgSender broken=new IMsgSender(){
            public SendResult send(String[] row){throw new IllegalStateException("secret");}
            public SendResult asyncSend(String[] row){return send(row);}
            public List<SendResult> sendBatch(List<String[]> rows){return List.of();}
        };
        IMsgSender limited=ProviderTrafficController.limit(broken,99801,99803);
        assertTrue(limited.send(new String[]{"x"}).isUnknown());
        var batch=limited.sendBatch(List.of(new String[]{"x"},new String[]{"y"}));
        assertEquals(2,batch.size());assertTrue(batch.stream().allMatch(SendResult::isUnknown));
    }
}
