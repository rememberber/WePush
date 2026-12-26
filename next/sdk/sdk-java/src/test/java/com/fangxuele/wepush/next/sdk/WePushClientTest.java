package com.fangxuele.wepush.next.sdk;

import com.fangxuele.wepush.next.service.api.ControlPlaneApi;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WePushClientTest {
    private HttpServer server;

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void callsPublicApiWithBearerTokenAndRetriesTransientStatus() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicInteger attempts = new AtomicInteger();
        AtomicReference<String> authorization = new AtomicReference<>();
        server.createContext("/api/v1/system/info", exchange -> {
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            int attempt = attempts.incrementAndGet();
            if (attempt == 1) {
                exchange.getResponseHeaders().add("Retry-After", "0");
                exchange.sendResponseHeaders(503, -1);
            } else {
                byte[] body = """
                        {"product":"WePush Next","version":"0.1.0","mode":"standalone","serverTime":"2026-08-22T10:00:00Z"}
                        """.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
            exchange.close();
        });
        server.start();

        try (WePushClient client = WePushClient.builder()
                .endpoint(URI.create("http://127.0.0.1:" + server.getAddress().getPort()))
                .token(() -> "test-token")
                .retryPolicy(new RetryPolicy(2, Duration.ZERO, Duration.ZERO))
                .build()) {
            assertEquals("WePush Next", client.system().info().product());
        }

        assertEquals(2, attempts.get());
        assertEquals("Bearer test-token", authorization.get());
    }

    @Test
    void rejectsEndpointsThatContainCredentials() {
        WePushClient.Builder builder = WePushClient.builder()
                .endpoint(URI.create("https://user:password@example.com"));

        assertThrows(IllegalStateException.class, builder::build);
    }

    @Test
    void listsAgentsThroughDedicatedSdkSurface() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/agents", exchange -> {
            byte[] body = """
                    [{"id":"agent_1","status":"ONLINE","agentVersion":"0.1.0","protocolVersion":1,
                    "operatingSystem":"Linux","architecture":"amd64","javaVersion":"21",
                    "maximumRuns":4,"activeRuns":1,"availableRuns":3,"providers":[],
                    "sessionId":"session_1","lastAgentSequence":2,"lastServiceSequence":1,
                    "connectedAt":"2026-08-22T10:00:00Z","lastSeenAt":"2026-08-22T10:00:01Z",
                    "disconnectedAt":null,"version":1,"links":{"self":"/api/v1/agents/agent_1"}}]
                    """.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();

        try (WePushClient client = WePushClient.builder()
                .endpoint(URI.create("http://127.0.0.1:" + server.getAddress().getPort())).build()) {
            assertEquals("agent_1", client.agents().list().getFirst().id());
        }
    }

    @Test
    void createsRunThroughRemoteApiWithoutDependingOnCore() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicReference<String> idempotencyKey = new AtomicReference<>();
        AtomicReference<String> requestMethod = new AtomicReference<>();
        server.createContext("/api/v1/workspaces/ws_default/jobs/job_1/runs", exchange -> {
            idempotencyKey.set(exchange.getRequestHeaders().getFirst("Idempotency-Key"));
            requestMethod.set(exchange.getRequestMethod());
            byte[] body = """
                    {
                      "id":"run_1","workspaceId":"ws_default","jobId":"job_1","state":"PENDING",
                      "stateReason":"manual","dryRun":true,
                      "counters":{"total":1,"succeeded":0,"failed":0,"unknown":0,"unsent":0,"skipped":0,"retried":0},
                      "createdAt":"2026-08-22T10:00:00Z","startedAt":null,"endedAt":null,
                      "updatedAt":"2026-08-22T10:00:00Z","version":0,"links":{}
                    }
                    """.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(202, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();

        try (WePushClient client = WePushClient.builder()
                .endpoint(URI.create("http://127.0.0.1:" + server.getAddress().getPort()))
                .build()) {
            ControlPlaneApi.RunResponse run = client.workspace("ws_default").createRun(
                    "job_1", "sdk-run-1", new ControlPlaneApi.CreateRunRequest(true, Map.of(), "manual", null));
            assertEquals("run_1", run.id());
        }

        assertEquals("POST", requestMethod.get());
        assertEquals("sdk-run-1", idempotencyKey.get());
    }

    @Test
    void pagesPersistedRunItemResults() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicReference<String> query = new AtomicReference<>();
        server.createContext("/api/v1/workspaces/ws_default/runs/run_1/items", exchange -> {
            query.set(exchange.getRequestURI().getQuery());
            byte[] body = """
                    {"items":[{"runId":"run_1","itemId":"alice","attempts":1,"state":"SUCCEEDED",
                    "providerCode":"DRY_RUN","diagnostic":"","externalRequestId":"",
                    "completedAt":"2026-08-22T10:00:00Z","metadata":{},"submissionStatus":"VALIDATED",
                    "deliveryStatus":"NOT_APPLICABLE","receiptReference":""}],
                    "page":{"nextCursor":"next.abc","hasMore":true}}
                    """.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();

        try (WePushClient client = WePushClient.builder()
                .endpoint(URI.create("http://127.0.0.1:" + server.getAddress().getPort())).build()) {
            ControlPlaneApi.RunItemResultPage page = client.workspace("ws_default")
                    .runItems("run_1", "cursor.abc", 1);
            assertEquals("alice", page.items().getFirst().itemId());
            assertEquals("VALIDATED", page.items().getFirst().submissionStatus());
            assertEquals("NOT_APPLICABLE", page.items().getFirst().deliveryStatus());
            assertEquals("next.abc", page.page().nextCursor());
        }
        assertEquals("limit=1&cursor=cursor.abc", query.get());
    }

    @Test
    void createsListsAndDownloadsRunArtifacts() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        String artifactJson = """
                {"id":"artifact_1","workspaceId":"ws_default","runId":"run_1",
                "type":"RUN_RESULTS_CSV","backend":"LOCAL_FILE","originalName":"run-results.csv",
                "contentType":"text/csv; charset=utf-8","size":7,"sha256":"abc","state":"READY",
                "expiresAt":"2026-08-23T10:00:00Z","pinned":false,"legalHold":false,
                "createdAt":"2026-08-22T10:00:00Z","readyAt":"2026-08-22T10:00:01Z",
                "deletedAt":null,"version":1,"links":{}}
                """;
        server.createContext("/api/v1/workspaces/ws_default/runs/run_1/artifacts/result-export", exchange -> {
            byte[] body = artifactJson.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(201, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/api/v1/workspaces/ws_default/runs/run_1/artifacts", exchange -> {
            byte[] body = ("[" + artifactJson + "]").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/api/v1/workspaces/ws_default/artifacts/artifact_1/content", exchange -> {
            byte[] body = "item_id".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/csv; charset=utf-8");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();

        try (WePushClient client = WePushClient.builder()
                .endpoint(URI.create("http://127.0.0.1:" + server.getAddress().getPort())).build()) {
            WorkspaceClient workspace = client.workspace("ws_default");
            assertEquals("artifact_1", workspace.createResultExport("run_1").id());
            assertEquals("RUN_RESULTS_CSV", workspace.runArtifacts("run_1").getFirst().type());
            try (InputStream content = workspace.downloadArtifact("artifact_1")) {
                assertEquals("item_id", new String(content.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
    }

    @Test
    void discoversScopedSessionRenamesWorkspaceAndReadsTypedTokenRoles() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicReference<String> method = new AtomicReference<>();
        AtomicReference<String> body = new AtomicReference<>();
        AtomicReference<String> auth = new AtomicReference<>();
        String token = """
                {"tokenId":"token_1","principalId":"p_1","name":"Test","expiresAt":"2026-12-31T00:00:00Z",
                 "revokedAt":null,"createdAt":"2026-12-26T00:00:00Z","lastUsedAt":null}""";
        server.createContext("/api/v1/session", exchange -> {
            auth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            respondJson(exchange, 200, """
                    {"securityEnabled":true,"systemAdministrator":false,"principalId":"p_1","tokenId":"token_1",
                     "workspaces":[{"id":"ws_1","name":"Original","status":"ACTIVE",
                      "createdAt":"2026-12-26T00:00:00Z","version":4,"role":"ADMIN"}]}
                    """);
        });
        server.createContext("/api/v1/workspaces/ws_1/api-tokens/detailed", exchange ->
                respondJson(exchange, 200, "[" + token.substring(0, token.length() - 1) + ",\"role\":\"VIEWER\"}]"));
        server.createContext("/api/v1/workspaces/ws_1/api-tokens", exchange -> respondJson(exchange, 200, "[" + token + "]"));
        server.createContext("/api/v1/workspaces/ws_1", exchange -> {
            method.set(exchange.getRequestMethod());
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            respondJson(exchange, 200, """
                    {"id":"ws_1","name":"Renamed","status":"ACTIVE","createdAt":"2026-12-26T00:00:00Z","version":5}
                    """);
        });
        server.start();

        try (WePushClient client = WePushClient.builder()
                .endpoint(URI.create("http://127.0.0.1:" + server.getAddress().getPort()))
                .token(() -> "test-scoped-token").build()) {
            var session = client.security().session();
            assertTrue(session.securityEnabled());
            assertTrue(!session.systemAdministrator());
            assertEquals("token_1", session.tokenId());
            assertEquals("ws_1", session.workspaces().getFirst().id());
            assertEquals(SecurityClient.Role.ADMIN, session.workspaces().getFirst().role());
            assertEquals("Bearer test-scoped-token", auth.get());

            var renamed = client.workspaces().rename("ws_1", "Renamed", 4);
            assertEquals("Renamed", renamed.name());
            assertEquals(5L, renamed.version());
            assertEquals("PATCH", method.get());
            var request = new com.fasterxml.jackson.databind.ObjectMapper().readTree(body.get());
            assertEquals("Renamed", request.get("name").asText());
            assertEquals(4L, request.get("version").asLong());

            // Existing strict legacy deserializer and constructor remain unchanged.
            assertEquals("token_1", client.security().tokens("ws_1").getFirst().tokenId());
            assertEquals(SecurityClient.Role.VIEWER, client.security().tokensDetailed("ws_1").getFirst().role());
            assertThrows(IllegalArgumentException.class, () -> client.workspaces().rename("../other", "Denied", 0));
        }
    }

    private static void respondJson(com.sun.net.httpserver.HttpExchange exchange, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    @Test
    void createsApiTokensThroughTheWorkspaceScopedSecurityEndpoint() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicReference<String> requestBody = new AtomicReference<>();
        server.createContext("/api/v1/workspaces/ws_blue/api-tokens", exchange -> {
            requestBody.set(new String(exchange.getRequestBody().readAllBytes(),
                    StandardCharsets.UTF_8));
            byte[] body = """
                    {"tokenId":"token_1","principalId":"principal_1","token":"wpu.secret",
                    "expiresAt":"2026-08-24T10:00:00Z","workspaceId":"ws_blue","role":"OPERATOR"}
                    """.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(201, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();

        try (WePushClient client = WePushClient.builder()
                .endpoint(URI.create("http://127.0.0.1:" + server.getAddress().getPort())).build()) {
            SecurityClient.IssuedToken issued = client.security().createToken(
                    "operator", "ws_blue", SecurityClient.Role.OPERATOR, "P1D");
            assertEquals("ws_blue", issued.workspaceId());
        }
        assertEquals("{\"name\":\"operator\",\"role\":\"OPERATOR\",\"ttl\":\"P1D\"}",
                requestBody.get());
    }

    @Test
    void streamsAudienceMultipartImport(@TempDir Path temporary) throws IOException {
        Path csv = temporary.resolve("recipients.csv");
        Files.writeString(csv, "itemId,mobile\nalice,13000000000\n", StandardCharsets.UTF_8);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicReference<String> requestType = new AtomicReference<>();
        AtomicReference<String> requestBody = new AtomicReference<>();
        server.createContext("/api/v1/workspaces/ws_default/audience-imports", exchange -> {
            requestType.set(exchange.getRequestHeaders().getFirst("Content-Type"));
            requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] body = """
                    {"id":"audimp_1","workspaceId":"ws_default","audienceId":null,"name":"Imported",
                    "format":"CSV","itemIdColumn":"itemId","fieldMapping":{"mobile":"mobile"},
                    "status":"PREVIEW_READY","totalRows":1,"acceptedRows":1,"rejectedRows":0,
                    "duplicateRows":0,"acceptedPreview":[],"errorPreview":[],
                    "createdAt":"2026-08-27T10:00:00Z","updatedAt":"2026-08-27T10:00:00Z",
                    "errorsUrl":"/errors.csv"}
                    """.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(201, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();

        try (WePushClient client = WePushClient.builder()
                .endpoint(URI.create("http://127.0.0.1:" + server.getAddress().getPort())).build()) {
            ControlPlaneApi.AudienceImportResponse preview = client.workspace("ws_default").uploadAudience(
                    csv, "Imported", null, "CSV", "itemId", Map.of("mobile", "mobile"), null);
            assertEquals(1, preview.acceptedRows());
        }
        assertTrue(requestType.get().startsWith("multipart/form-data; boundary=wepush-"));
        assertTrue(requestBody.get().contains("itemId,mobile"));
        assertTrue(requestBody.get().contains("{\"mobile\":\"mobile\"}"));
    }
}
