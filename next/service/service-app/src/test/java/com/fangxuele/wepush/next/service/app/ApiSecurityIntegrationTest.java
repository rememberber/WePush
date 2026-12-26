package com.fangxuele.wepush.next.service.app;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ApiSecurityIntegrationTest {
    private static final String ADMIN = "test-bootstrap-token-that-is-at-least-32-characters";
    private static final Path ROOT = Path.of(System.getProperty("java.io.tmpdir"),
            "wepush-next-security-" + UUID.randomUUID());

    @DynamicPropertySource
    static void configuration(DynamicPropertyRegistry registry) {
        registry.add("wepush.database.path", () -> ROOT.resolve("service.db").toString());
        registry.add("wepush.secret.master-key-path", () -> ROOT.resolve("master-key.json").toString());
        registry.add("wepush.agent.identity.ca-key-path", () -> ROOT.resolve("ca-key.pem").toString());
        registry.add("wepush.agent.identity.ca-certificate-path", () -> ROOT.resolve("ca.pem").toString());
        registry.add("wepush.agent.grpc.port", () -> "0");
        registry.add("wepush.security.enabled", () -> "true");
        registry.add("wepush.security.bootstrap-token", () -> ADMIN);
        registry.add("server.shutdown", () -> "immediate");
    }

    @LocalServerPort
    private int port;

    private final HttpClient http = HttpClient.newHttpClient();
    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();

    @Test
    void enforcesWorkspaceRolesAndWritesAuditEvents() throws Exception {
        assertEquals(401, get("/api/v1/workspaces/ws_default/accounts", null).statusCode());
        assertEquals(200, get("/api/v1/workspaces/ws_default/accounts", ADMIN).statusCode());

        HttpResponse<String> issued = post("/api/v1/workspaces/ws_default/api-tokens", ADMIN,
                "{\"name\":\"readonly\",\"role\":\"VIEWER\",\"ttl\":\"P1D\"}");
        assertEquals(201, issued.statusCode(), issued.body());
        JsonNode issuedBody = json.readTree(issued.body());
        String viewer = issuedBody.get("token").textValue();
        String viewerTokenId = issuedBody.get("tokenId").textValue();
        assertEquals(200, get("/api/v1/workspaces/ws_default/accounts", viewer).statusCode());
        assertEquals(403, post("/api/v1/workspaces/ws_default/accounts", viewer,
                "{}").statusCode());

        HttpResponse<String> administratorIssued = post(
                "/api/v1/workspaces/ws_default/api-tokens", ADMIN,
                "{\"name\":\"workspace-admin\",\"role\":\"ADMIN\",\"ttl\":\"P1D\"}");
        assertEquals(201, administratorIssued.statusCode(), administratorIssued.body());
        String workspaceAdministrator = json.readTree(administratorIssued.body())
                .get("token").textValue();
        HttpResponse<String> workspaceCreated = post("/api/v1/workspaces", ADMIN,
                "{\"name\":\"Other tenant\"}");
        assertEquals(201, workspaceCreated.statusCode(), workspaceCreated.body());
        JsonNode otherWorkspace = json.readTree(workspaceCreated.body());
        String otherWorkspaceId = otherWorkspace.get("id").textValue();
        assertEquals(403, post("/api/v1/workspaces/" + otherWorkspaceId + "/api-tokens",
                workspaceAdministrator,
                "{\"name\":\"forbidden\",\"role\":\"ADMIN\",\"ttl\":\"P1D\"}")
                .statusCode());
        assertEquals(403, post("/api/v1/workspaces/" + otherWorkspaceId
                        + "/agent-enrollment-tokens", workspaceAdministrator,
                "{\"name\":\"forbidden\",\"ttl\":\"PT10M\"}").statusCode());
        assertEquals(403, get("/api/v1/workspaces", workspaceAdministrator).statusCode());
        HttpResponse<String> scopedTokens = get(
                "/api/v1/workspaces/ws_default/api-tokens", workspaceAdministrator);
        assertEquals(200, scopedTokens.statusCode(), scopedTokens.body());
        assertTrue(!scopedTokens.body().contains("token_bootstrap"));
        assertEquals(403, delete("/api/v1/workspaces/" + otherWorkspaceId
                + "/api-tokens/" + viewerTokenId, workspaceAdministrator).statusCode());
        assertEquals(204, delete("/api/v1/workspaces/ws_default/api-tokens/" + viewerTokenId,
                workspaceAdministrator).statusCode());
        assertEquals(201, post("/api/v1/workspaces/" + otherWorkspaceId + "/api-tokens", ADMIN,
                "{\"name\":\"tenant-admin\",\"role\":\"ADMIN\",\"ttl\":\"P1D\"}")
                .statusCode());

        HttpResponse<String> audit = get(
                "/api/v1/workspaces/ws_default/audit-events?limit=100", ADMIN);
        assertEquals(200, audit.statusCode(), audit.body());
        JsonNode events = json.readTree(audit.body());
        assertTrue(events.get("items").isArray());
        assertTrue(events.toString().contains("DENIED"));
    }

    @Test
    void supportsScopedSessionsWorkspaceRenameAndTokenManagementWithoutPrivilegeEscalation() throws Exception {
        assertEquals(401, get("/api/v1/session", null).statusCode());
        assertEquals(401, get("/api/v1/session", "invalid-token").statusCode());
        JsonNode adminSession = json.readTree(get("/api/v1/session", ADMIN).body());
        assertTrue(adminSession.get("securityEnabled").asBoolean());
        assertTrue(adminSession.get("systemAdministrator").asBoolean());
        assertEquals("token_bootstrap", adminSession.get("tokenId").asText());
        assertTrue(!adminSession.toString().contains(ADMIN));

        JsonNode created = json.readTree(post("/api/v1/workspaces", ADMIN,
                "{\"name\":\"Scoped UI workspace\"}").body());
        String workspaceId = created.get("id").asText();
        String path = "/api/v1/workspaces/" + workspaceId;
        JsonNode viewer = issue(path, "VIEWER");
        JsonNode operator = issue(path, "OPERATOR");
        JsonNode administrator = issue(path, "ADMIN");
        String receipt = path + "/runs/not-a-run/receipt-check";
        assertEquals(401, post(receipt, null, "{\"itemId\":\"fixture\"}").statusCode());
        assertEquals(403, post(receipt, viewer.get("token").asText(), "{\"itemId\":\"fixture\"}").statusCode());
        assertEquals(404, post(receipt, operator.get("token").asText(), "{\"itemId\":\"fixture\"}").statusCode());
        assertEquals(403, post("/api/v1/workspaces/ws_default/runs/not-a-run/receipt-check",
                operator.get("token").asText(), "{\"itemId\":\"fixture\"}").statusCode());

        for (JsonNode issued : java.util.List.of(viewer, operator, administrator)) {
            String token = issued.get("token").asText();
            HttpResponse<String> response = get("/api/v1/session", token);
            assertEquals(200, response.statusCode(), response.body());
            assertEquals("no-store", response.headers().firstValue("Cache-Control").orElseThrow());
            JsonNode session = json.readTree(response.body());
            assertTrue(session.get("securityEnabled").asBoolean());
            assertTrue(!session.get("systemAdministrator").asBoolean());
            assertEquals(issued.get("tokenId").asText(), session.get("tokenId").asText());
            assertEquals(1, session.get("workspaces").size());
            assertEquals(workspaceId, session.get("workspaces").get(0).get("id").asText());
            assertEquals(issued.get("role").asText(), session.get("workspaces").get(0).get("role").asText());
            assertTrue(!session.toString().contains(token));
            assertTrue(!session.toString().contains("ws_default"));
            // Real Web/Desktop startup calls for a scoped identity.
            assertEquals(200, get("/api/v1/system/info", token).statusCode());
            assertEquals(200, get("/api/v1/providers", token).statusCode());
            assertEquals(200, get(path + "/overview", token).statusCode());
            assertEquals(403, get("/api/v1/workspaces", token).statusCode());
            assertEquals(403, get("/api/v1/agents", token).statusCode());
            assertEquals(403, get("/api/v1/workspaces/ws_default/overview", token).statusCode());
            assertEquals(403, post("/api/v1/workspaces", token, "{\"name\":\"denied\"}").statusCode());
        }

        String rename = "{\"name\":\"New name\",\"version\":" + created.get("version").asLong() + "}";
        for (JsonNode issued : java.util.List.of(viewer, operator)) {
            String token = issued.get("token").asText();
            assertEquals(403, patch(path, token, rename).statusCode());
            assertEquals(403, get(path + "/api-tokens", token).statusCode());
            assertEquals(403, get(path + "/api-tokens/detailed", token).statusCode());
            assertEquals(403, delete(path + "/api-tokens/" + administrator.get("tokenId").asText(), token).statusCode());
        }
        String workspaceAdmin = administrator.get("token").asText();
        assertEquals(403, patch("/api/v1/workspaces/ws_default", workspaceAdmin, rename).statusCode());
        assertEquals(400, patch(path, workspaceAdmin, "{\"name\":\"no version\"}").statusCode());
        HttpResponse<String> renamed = patch(path, workspaceAdmin, rename);
        assertEquals(200, renamed.statusCode(), renamed.body());
        JsonNode updated = json.readTree(renamed.body());
        assertEquals("New name", updated.get("name").asText());
        assertEquals(workspaceId, updated.get("id").asText());
        assertEquals(created.get("version").asLong() + 1, updated.get("version").asLong());
        assertEquals(409, patch(path, workspaceAdmin, rename).statusCode());

        JsonNode originalList = json.readTree(get(path + "/api-tokens", workspaceAdmin).body());
        assertEquals(3, originalList.size());
        assertTrue(!originalList.get(0).has("role")); // 1.3 SDK rejects unknown JSON properties.
        JsonNode tokenList = json.readTree(get(path + "/api-tokens/detailed", workspaceAdmin).body());
        assertEquals(3, tokenList.size());
        assertTrue(!tokenList.toString().contains("tokenHash"));
        assertTrue(!tokenList.toString().contains(viewer.get("token").asText()));
        assertTrue(java.util.stream.StreamSupport.stream(tokenList.spliterator(), false).anyMatch(
                item -> "VIEWER".equals(item.get("role").asText())));
        String viewerTokenId = viewer.get("tokenId").asText();
        assertEquals(404, delete(path + "/api-tokens/token_bootstrap", ADMIN).statusCode());
        assertEquals(204, delete(path + "/api-tokens/" + viewerTokenId, workspaceAdmin).statusCode());
        assertEquals(401, get("/api/v1/session", viewer.get("token").asText()).statusCode());
        JsonNode revoked = json.readTree(get(path + "/api-tokens", workspaceAdmin).body());
        assertTrue(java.util.stream.StreamSupport.stream(revoked.spliterator(), false).anyMatch(
                item -> viewerTokenId.equals(item.get("tokenId").asText()) && !item.get("revokedAt").isNull()));
    }

    private JsonNode issue(String path, String role) throws Exception {
        HttpResponse<String> response = post(path + "/api-tokens", ADMIN,
                "{\"name\":\"scoped " + role + "\",\"role\":\"" + role + "\",\"ttl\":\"P1D\"}");
        assertEquals(201, response.statusCode(), response.body());
        return json.readTree(response.body());
    }

    private HttpResponse<String> patch(String path, String token, String body) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(uri(path))
                .header("Content-Type", "application/json")
                .method("PATCH", HttpRequest.BodyPublishers.ofString(body));
        if (token != null) request.header("Authorization", "Bearer " + token);
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> get(String path, String token) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(uri(path)).GET();
        if (token != null) request.header("Authorization", "Bearer " + token);
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> post(String path, String token, String body) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(uri(path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (token != null) request.header("Authorization", "Bearer " + token);
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> delete(String path, String token) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(uri(path)).DELETE();
        if (token != null) request.header("Authorization", "Bearer " + token);
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private URI uri(String path) {
        return URI.create("http://127.0.0.1:" + port + path);
    }
}
