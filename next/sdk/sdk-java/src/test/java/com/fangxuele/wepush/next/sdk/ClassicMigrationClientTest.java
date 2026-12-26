package com.fangxuele.wepush.next.sdk;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class ClassicMigrationClientTest {
    @TempDir Path temp;
    @Test void uploadsExactBinaryWithoutRetryOrRedirectAndRequiresBackupConfirmation() throws Exception {
        Path fixture=temp.resolve("synthetic.db");
        byte[] data="SQLite format 3\0synthetic fixture for transport only".getBytes(StandardCharsets.UTF_8);
        Files.write(fixture,data);
        String fingerprint="a".repeat(64);
        AtomicInteger previews=new AtomicInteger(), commits=new AtomicInteger(), redirects=new AtomicInteger();
        HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/api/v1/workspaces/ws_1/classic-migration/preview",exchange->{
            previews.incrementAndGet();assertEquals("application/octet-stream",exchange.getRequestHeaders().getFirst("Content-Type"));
            assertEquals("Bearer test",exchange.getRequestHeaders().getFirst("Authorization"));
            assertArrayEquals(data,exchange.getRequestBody().readAllBytes());
            byte[] body=("{\"sha256\":\"test\",\"fingerprint\":\""+fingerprint+"\",\"entries\":[],\"readyCount\":1,\"skippedCount\":0,\"duplicateCount\":0}").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type","application/json");exchange.sendResponseHeaders(200,body.length);exchange.getResponseBody().write(body);exchange.close();
        });
        server.createContext("/api/v1/workspaces/ws_1/classic-migration/commit",exchange->{
            int attempt=commits.incrementAndGet();assertEquals("fingerprint="+fingerprint+"&backupConfirmed=true",exchange.getRequestURI().getQuery());
            assertArrayEquals(data,exchange.getRequestBody().readAllBytes());
            if(attempt==1){exchange.sendResponseHeaders(503,-1);}
            else if(attempt==2){exchange.getResponseHeaders().add("Location","/redirected");exchange.sendResponseHeaders(307,-1);}
            else{byte[] body="{\"imported\":1,\"accounts\":1,\"messages\":0,\"audiences\":0}".getBytes(StandardCharsets.UTF_8);exchange.sendResponseHeaders(200,body.length);exchange.getResponseBody().write(body);}
            exchange.close();
        });
        server.createContext("/redirected",exchange->{redirects.incrementAndGet();exchange.sendResponseHeaders(200,-1);exchange.close();});
        server.start();
        try(WePushClient client=WePushClient.builder().endpoint(URI.create("http://127.0.0.1:"+server.getAddress().getPort())).token(()->"test")
                .retryPolicy(new RetryPolicy(3,Duration.ZERO,Duration.ZERO)).build()) {
            var ws=client.workspace("ws_1");
            var preview=ws.previewClassicMigration(fixture);assertEquals(fingerprint,preview.fingerprint());
            assertThrows(IllegalArgumentException.class,()->ws.commitClassicMigration(fixture,fingerprint,false));assertEquals(0,commits.get());
            assertEquals(503,assertThrows(WePushException.class,()->ws.commitClassicMigration(fixture,fingerprint,true)).statusCode());assertEquals(1,commits.get());
            assertEquals(307,assertThrows(WePushException.class,()->ws.commitClassicMigration(fixture,fingerprint,true)).statusCode());assertEquals(2,commits.get());assertEquals(0,redirects.get());
            assertEquals(1,ws.commitClassicMigration(fixture,fingerprint,true).imported());assertEquals(1,previews.get());
        }finally{server.stop(0);}
        try(WePushClient client=WePushClient.builder().endpoint(URI.create("http://example.invalid")).build()) {
            assertThrows(IllegalArgumentException.class,()->client.workspace("ws_1").previewClassicMigration(fixture));
        }
    }
}
