package com.fangxuele.wepush.next.provider.standard;

import com.fangxuele.wepush.next.core.api.*;
import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AliyunSmsReceiptQueryTest {
    private static final Instant COMPLETED=Instant.parse("2026-12-26T12:00:00Z");
    private static String response(int status,String phone) {
        return """
          {"Code":"OK","TotalCount":1,"SmsSendDetailDTOs":{"SmsSendDetailDTO":[
            {"PhoneNum":"%s","TemplateCode":"SMS_TEST","SendDate":"2026-12-26 19:59:59","SendStatus":%d}]}}
          """.formatted(phone,status);
    }
    @Test void correlatesExactRecipientTemplateAndTimeAndRejectsAmbiguity() throws Exception {
        var read=StandardProviderSupport.JSON;
        assertEquals("DELIVERED",AliyunSmsReceiptQuery.classify(read.readTree(response(3,"13800138000")),"13800138000","SMS_TEST",COMPLETED));
        assertEquals("DELIVERY_FAILED",AliyunSmsReceiptQuery.classify(read.readTree(response(2,"13800138000")),"13800138000","SMS_TEST",COMPLETED));
        assertEquals("UNKNOWN",AliyunSmsReceiptQuery.classify(read.readTree(response(3,"13800138001")),"13800138000","SMS_TEST",COMPLETED));
        assertEquals("UNKNOWN",AliyunSmsReceiptQuery.classify(read.readTree(response(3,"13800138000")),"13800138000","OTHER",COMPLETED));
        assertEquals("UNKNOWN",AliyunSmsReceiptQuery.classify(read.readTree(response(3,"13800138000")),"13800138000","SMS_TEST",COMPLETED.minusSeconds(600)));
        assertEquals("UNKNOWN",AliyunSmsReceiptQuery.classify(read.readTree(response(1,"13800138000")),"13800138000","SMS_TEST",COMPLETED));
    }
    @Test void sendsOnlySignedQueryToLoopback() throws Exception {
        var endpoint=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        var observed=new AtomicReference<String>();
        endpoint.createContext("/",ex->{
            observed.set(ex.getRequestURI().getRawQuery());
            byte[] data=response(3,"13800138000").getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200,data.length); try(var out=ex.getResponseBody()){out.write(data);}
        });
        endpoint.start();
        try {
            var config=new ConfigDocument("test","1",ConfigDocument.JSON_MEDIA_TYPE,
                    """
                    {"accessKeyId":"fixture","accessKeySecret":{"namespace":"test","name":"secret","version":"1"}}
                    """.getBytes(StandardCharsets.UTF_8));
            var query=new AliyunSmsReceiptQuery(URI.create("http://127.0.0.1:"+endpoint.getAddress().getPort()+"/"));
            assertEquals("DELIVERED",query.query(config,ref->InMemorySecretValue.of("fixture-secret"),
                "13800138000","biz-1","SMS_TEST",COMPLETED,COMPLETED.plusSeconds(1)));
            assertTrue(observed.get().contains("Action=QuerySendDetails"));
            assertTrue(observed.get().contains("BizId=biz-1"));
            assertTrue(observed.get().contains("Signature="));
            assertFalse(observed.get().contains("SendSms"));
        } finally {endpoint.stop(0);}
    }
}
