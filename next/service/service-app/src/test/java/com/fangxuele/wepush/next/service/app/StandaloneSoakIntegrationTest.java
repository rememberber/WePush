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
import java.time.Instant;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.Map;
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
        int volume = Integer.getInteger("wepush.soak.large.items", 0);
        int volumeTimeout = Integer.getInteger("wepush.soak.large.timeout.seconds", 1800);
        assertThat(volume).isBetween(0, 100_000);
        assertThat(volumeTimeout).isBetween(20, 3600);
        Path evidence = Path.of("target", "quality-reports", "synthetic-soak.json");
        Files.deleteIfExists(evidence);
        Instant started = Instant.now();
        long totalStarted = System.nanoTime();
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
            // Volume is a single separately measured, persisted Service Dry Run.
            // The ordinary repeated soak remains small so 24h does not accumulate 100k rows per tick.
            Map<String, Object> volumeReport = volume == 0 ? Map.of("items", 0)
                    : validateVolume(client, ws, account, message, volume, volumeTimeout);
            Instant steadyStarted = Instant.now();
            long steadyTick = System.nanoTime();
            long deadline = steadyTick + TimeUnit.SECONDS.toNanos(seconds);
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
                            validateCounters(state, 1);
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
            Map<String, Object> report = new LinkedHashMap<>();
            report.put("schemaVersion", 1);
            report.put("database", "postgresql".equalsIgnoreCase(System.getenv("WEPUSH_SOAK_DATABASE")) ? "postgresql" : "sqlite");
            report.put("startedAt", started.toString());
            report.put("steadyStartedAt", steadyStarted.toString());
            report.put("endedAt", Instant.now().toString());
            report.put("requestedSteadySeconds", seconds);
            report.put("actualSteadyMillis", TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - steadyTick));
            report.put("totalElapsedMillis", TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - totalStarted));
            report.put("commit", System.getenv().getOrDefault("GITHUB_SHA", "local-not-attested"));
            report.put("javaVersion", System.getProperty("java.version"));
            report.put("os", System.getProperty("os.name"));
            report.put("architecture", System.getProperty("os.arch"));
            report.put("availableProcessors", Runtime.getRuntime().availableProcessors());
            report.put("maxHeapBytes", Runtime.getRuntime().maxMemory());
            report.put("peakSteadyHeapBytes", maximumUsed);
            report.put("readinessChecks", checks);
            report.put("steadyDryRuns", runs);
            report.put("steadySucceededItems", runs);
            report.put("failedItems", 0);
            report.put("unknownItems", 0);
            report.put("realDispatches", 0);
            report.put("finalBacklog", gauge(metrics,"wepush_runs_backlog"));
            report.put("metricsValid", gauge(metrics,"wepush_metrics_valid"));
            report.put("volume", volumeReport);
            Files.createDirectories(evidence.getParent());
            json.writerWithDefaultPrettyPrinter().writeValue(evidence.toFile(), report);
            System.out.println("Synthetic quality evidence: " + json.writeValueAsString(report));
        }
    }
    private Map<String, Object> validateVolume(HttpClient client, String ws, String account,
            String message, int count, int timeoutSeconds) throws Exception {
        long started = System.nanoTime();
        var recipients = json.createArrayNode();
        for (int i = 0; i < count; i++) {
            recipients.addObject().put("itemId", "synthetic-" + i).putObject("fields").put("text", "fixture");
        }
        var audienceRequest = json.createObjectNode().put("name", "isolated-volume");
        audienceRequest.set("recipients", recipients);
        JsonNode audience = post(client, ws + "/audiences", json.writeValueAsString(audienceRequest), 201, null);
        assertThat(audience.path("recordCount").asInt()).isEqualTo(count);
        String job = post(client, ws + "/jobs", json.writeValueAsString(Map.of(
                "name", "isolated-volume-job", "accountId", account, "messageId", message,
                "audienceId", audience.path("id").asText(), "enabled", true)), 201, null).path("id").asText();
        String body = "{\"dryRun\":true,\"reason\":\"isolated-volume\"}";
        String key = UUID.randomUUID().toString();
        String run = post(client, ws + "/jobs/" + job + "/runs", body, 202, key).path("id").asText();
        assertThat(post(client, ws + "/jobs/" + job + "/runs", body, 200, key).path("id").asText()).isEqualTo(run);
        long acceptedAt = System.nanoTime();
        long deadline = acceptedAt + TimeUnit.SECONDS.toNanos(timeoutSeconds);
        long peakHeap = 0;
        JsonNode completed = null;
        while (System.nanoTime() < deadline) {
            JsonNode state = json.readTree(get(client, ws + "/runs/" + run));
            assertThat(state.path("dryRun").asBoolean()).isTrue();
            Runtime rt = Runtime.getRuntime();
            peakHeap = Math.max(peakHeap, rt.totalMemory() - rt.freeMemory());
            assertThat(peakHeap).isLessThan(rt.maxMemory() * 95 / 100);
            if (state.hasNonNull("endedAt")) {
                validateCounters(state, count);
                completed = state;
                break;
            }
            Thread.sleep(250);
        }
        assertThat(completed).as("volume run terminal within bounded timeout").isNotNull();
        long executionMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - acceptedAt);

        // Walk every persisted result page, checking exact item identity, uniqueness,
        // receipt classification and completion. A total counter alone is insufficient.
        BitSet seen = new BitSet(count);
        int pages = 0;
        String cursor = "";
        do {
            assertThat(++pages).isLessThanOrEqualTo((count + 499) / 500);
            String suffix = cursor.isEmpty() ? "" : "&cursor=" +
                    java.net.URLEncoder.encode(cursor, java.nio.charset.StandardCharsets.UTF_8);
            JsonNode page = json.readTree(get(client, ws + "/runs/" + run + "/items?limit=500" + suffix));
            assertThat(page.path("items").size()).isPositive();
            for (JsonNode item : page.path("items")) {
                assertThat(item.path("itemId").asText()).startsWith("synthetic-");
                int index = Integer.parseInt(item.path("itemId").asText().substring("synthetic-".length()));
                assertThat(index).isBetween(0, count - 1);
                assertThat(seen.get(index)).as("duplicate item %d", index).isFalse();
                seen.set(index);
                assertThat(item.path("state").asText()).isEqualTo("SUCCEEDED");
                assertThat(item.path("submissionStatus").asText()).isEqualTo("VALIDATED");
                assertThat(item.path("deliveryStatus").asText()).isEqualTo("NOT_APPLICABLE");
                assertThat(item.path("receiptReference").asText()).isEmpty();
            }
            boolean more = page.at("/page/hasMore").asBoolean();
            String next = page.at("/page/nextCursor").asText("");
            if (more) assertThat(next).isNotBlank().isNotEqualTo(cursor);
            cursor = more ? next : "";
        } while (!cursor.isEmpty());
        assertThat(seen.cardinality()).isEqualTo(count);
        return Map.of("items", count, "persistedResults", seen.cardinality(), "pages", pages,
                "executionMillis", executionMillis, "elapsedMillis",
                TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started), "peakSampledHeapBytes", peakHeap,
                "failed", 0, "unknown", 0, "realDispatches", 0);
    }

    private static void validateCounters(JsonNode state, int expected) {
        assertThat(state.path("state").asText()).isEqualTo("SUCCEEDED");
        assertThat(state.path("dryRun").asBoolean()).isTrue();
        assertThat(state.at("/counters/total").asLong()).isEqualTo(expected);
        assertThat(state.at("/counters/succeeded").asLong()).isEqualTo(expected);
        for (String counter : new String[]{"failed", "unknown", "unsent", "skipped", "retried"}) {
            assertThat(state.at("/counters/" + counter).asLong(-1)).as(counter).isZero();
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
        var b=req(path).timeout(Duration.ofSeconds(120)).header("Content-Type","application/json");if(key!=null)b.header("Idempotency-Key",key);
        var response=client.send(b.POST(HttpRequest.BodyPublishers.ofString(body)).build(),HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(code);return json.readTree(response.body());
    }
}
