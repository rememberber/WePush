package com.fangxuele.wepush.next.service.app;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@EnabledIfSystemProperty(named = "wepush.soak.seconds", matches = "[1-9][0-9]*")
class StandaloneSoakIntegrationTest {
    private static final Path ROOT = temporaryDirectory();
    static { System.out.println("Isolated synthetic soak directory: " + ROOT); }
    private static Path temporaryDirectory() {
        try { return Files.createTempDirectory("wepush-next-soak-"); }
        catch (Exception e) { throw new IllegalStateException(e); }
    }
    @LocalServerPort int port;
    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();
    @DynamicPropertySource static void properties(DynamicPropertyRegistry r) {
        boolean pg = "postgresql".equalsIgnoreCase(System.getenv("WEPUSH_SOAK_DATABASE"));
        if (pg) {
            // Dedicated ephemeral database managed by GitHub Actions only.
            if (!"true".equals(System.getenv("GITHUB_ACTIONS"))) throw new IllegalStateException("PostgreSQL soak requires isolated CI service");
            r.add("wepush.database.kind", () -> "postgresql");
            r.add("wepush.database.url", () -> "jdbc:postgresql://127.0.0.1:5432/wepush");
            r.add("wepush.database.username", () -> "wepush");
            r.add("wepush.database.password", () -> "wepush-test");
        } else {
            r.add("wepush.database.kind", () -> "sqlite");
            r.add("wepush.database.path", () -> ROOT.resolve("soak.db").toString());
        }
        r.add("wepush.mode", () -> "standalone");
        r.add("wepush.execution.mode", () -> "embedded");
        r.add("wepush.security.enabled", () -> "false");
        r.add("wepush.secret.master-key-path", () -> ROOT.resolve("master.json").toString());
        r.add("wepush.secret.master-key-base64", () -> "");
        r.add("wepush.artifact.kind", () -> "local");
        r.add("wepush.artifact.root", () -> ROOT.resolve("artifacts").toString());
        r.add("wepush.agent.identity.ca-key-path", () -> ROOT.resolve("ca-key.pem").toString());
        r.add("wepush.agent.identity.ca-certificate-path", () -> ROOT.resolve("ca-cert.pem").toString());
        r.add("wepush.agent.grpc.address", () -> "127.0.0.1");
        r.add("wepush.agent.grpc.port", () -> "0");
        r.add("server.address", () -> "127.0.0.1");
        r.add("wepush.metrics.sample-interval", () -> "PT1S");
    }

    @Test void installationAndBusinessStayHealthy() throws Exception {
        long seconds = Long.parseLong(System.getProperty("wepush.soak.seconds"));
        assertThat(seconds).isBetween(5L, 86400L);
        String ws = "/api/v1/workspaces/ws_default";
        try (HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()) {
            String account = post(client, ws+"/accounts", """
                    {"name":"soak-fixture","providerId":"wepush.http","providerVersion":"0.1.0","configuration":{"baseUrl":"https://example.invalid","auth":{"type":"NONE"}}}
                    """,201,null).get("id").asText();
            String message = post(client, ws+"/messages", """
                    {"name":"soak-message","providerId":"wepush.http","providerVersion":"0.1.0","content":{"method":"POST","path":"/never-deliver","bodyTemplate":"{{text}}"}}
                    """,201,null).get("id").asText();
            String audience = post(client, ws+"/audiences", """
                    {"name":"soak-audience","recipients":[{"itemId":"synthetic","fields":{"text":"fixture"}}]}
                    """,201,null).get("id").asText();
            String job = post(client, ws+"/jobs", """
                    {"name":"soak-job","accountId":"%s","messageId":"%s","audienceId":"%s","enabled":true}
                    """.formatted(account,message,audience),201,null).get("id").asText();
            long deadline = System.nanoTime()+TimeUnit.SECONDS.toNanos(seconds);
            int checks = 0, runs = 0;
            long nextRun=0, maximumUsed=0, nextInstallation=0;
            while (System.nanoTime()<deadline) {
                String health=get(client,"/actuator/health/readiness");
                assertThat(json.readTree(health).path("status").asText()).isEqualTo("UP");
                if (System.nanoTime() >= nextInstallation) {
                    assertThat(get(client,"/actuator/health/installation")).contains("DRY_RUN");
                    nextInstallation = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
                }
                assertThat(json.readTree(get(client,"/api/v1/system/info")).path("product").asText()).isEqualTo("WePush Next");
                if (System.nanoTime()>=nextRun) {
                    String key=UUID.randomUUID().toString();
                    String run = post(client,ws+"/jobs/"+job+"/runs",json.writeValueAsString(java.util.Map.of("dryRun",true,"reason","isolated-soak")),202,key).get("id").asText();
                    assertThat(post(client,ws+"/jobs/"+job+"/runs",json.writeValueAsString(java.util.Map.of("dryRun",true,"reason","isolated-soak")),200,key).get("id").asText()).isEqualTo(run);
                    long settle=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
                    boolean done=false;
                    while(System.nanoTime()<settle) {
                        JsonNode state=json.readTree(get(client,ws+"/runs/"+run));
                        if(state.hasNonNull("endedAt")) {
                            assertThat(state.get("state").asText()).isEqualTo("SUCCEEDED");
                            assertThat(state.at("/counters/succeeded").asInt()).isEqualTo(1);
                            assertThat(state.at("/counters/failed").asInt()).isZero();
                            done=true;break;
                        }
                        Thread.sleep(100);
                    }
                    assertThat(done).as("run terminal within 20 sec").isTrue();
                    runs++;
                    nextRun=System.nanoTime()+TimeUnit.SECONDS.toNanos(seconds >= 300 ? 10 : 1);
                }
                Runtime rt=Runtime.getRuntime();
                long used=rt.totalMemory()-rt.freeMemory();
                maximumUsed=Math.max(maximumUsed,used);
                assertThat(used).isLessThan(rt.maxMemory()*95/100);
                checks++;
                Thread.sleep(seconds >= 300 ? 1000 : 250);
            }
            assertThat(checks).isPositive();
            assertThat(runs).isPositive();
            String metrics=get(client,"/actuator/prometheus");
            assertThat(metrics).contains("wepush_runs_backlog","wepush_items_unknown_recent","wepush_agents_offline","wepush_metrics_valid");
            assertThat(gauge(metrics,"wepush_metrics_valid")).isEqualTo(1.0);
            assertThat(gauge(metrics,"wepush_runs_backlog")).isLessThanOrEqualTo(1.0);
            assertThat(gauge(metrics,"wepush_items_failed_recent")).isZero();
            assertThat(gauge(metrics,"wepush_items_unknown_recent")).isZero();
            System.out.printf("Soak: %d checks %d dry runs peak used heap %d bytes duration %d seconds%n",checks,runs,maximumUsed,seconds);
        }
    }
    private static double gauge(String metrics, String name) {
        String line = metrics.lines().filter(v -> v.startsWith(name + "{") || v.startsWith(name + " ")).findFirst().orElseThrow();
        return Double.parseDouble(line.substring(line.lastIndexOf(' ') + 1));
    }
    private HttpRequest.Builder req(String path) { return HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+path)).timeout(Duration.ofSeconds(10)); }
    private String get(HttpClient client,String path)throws Exception {
        var response=client.send(req(path).GET().build(),HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);return response.body();
    }
    private JsonNode post(HttpClient client,String path,String body,int code,String key)throws Exception {
        var b=req(path).header("Content-Type","application/json");if(key!=null)b.header("Idempotency-Key",key);
        var response=client.send(b.POST(HttpRequest.BodyPublishers.ofString(body)).build(),HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(code);return json.readTree(response.body());
    }
}
