package com.fangxuele.wepush.next.service.app;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;

class ServiceRestartIntegrationTest {
    @TempDir Path root;
    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();
    private ConfigurableApplicationContext start() {
        return new SpringApplicationBuilder(WePushNextServiceApplication.class).run(
                "--server.port=0","--server.address=127.0.0.1",
                "--wepush.mode=standalone","--wepush.execution.mode=embedded",
                "--wepush.security.enabled=false","--wepush.database.kind=sqlite",
                "--wepush.database.path="+root.resolve("service.db"),
                "--wepush.secret.master-key-path="+root.resolve("key.json"),
                "--wepush.secret.master-key-base64=",
                "--wepush.artifact.kind=local","--wepush.artifact.root="+root.resolve("artifacts"),
                "--wepush.agent.identity.ca-key-path="+root.resolve("ca.pem"),
                "--wepush.agent.identity.ca-certificate-path="+root.resolve("ca-cert.pem"),
                "--wepush.agent.grpc.address=127.0.0.1","--wepush.agent.grpc.port=0",
                "--spring.config.location=classpath:/application.yaml");
    }
    private String url(ConfigurableApplicationContext ctx) {
        return "http://127.0.0.1:"+((WebServerApplicationContext)ctx).getWebServer().getPort();
    }
    @Test void persistedDryRunReplaysAfterServiceRestart() throws Exception {
        String ws="/api/v1/workspaces/ws_default";
        String job,run,disconnectedBase;
        try(HttpClient client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build()) {
            try(var ctx=start()) {
                String base=url(ctx);
                disconnectedBase = base;
                String account=create(client,base+ws+"/accounts",Map.of("name","restart-fixture","providerId","wepush.http","providerVersion","0.1.0",
                        "configuration",Map.of("baseUrl","https://example.invalid","auth",Map.of("type","NONE"))),201,null);
                String message=create(client,base+ws+"/messages",Map.of("name","restart-msg","providerId","wepush.http","providerVersion","0.1.0",
                        "content",Map.of("method","POST","path","/never-deliver","bodyTemplate","{{text}}")),201,null);
                String audience=create(client,base+ws+"/audiences",Map.of("name","restart-audience","recipients",java.util.List.of(Map.of("itemId","fixture","fields",Map.of("text","fixture")))),201,null);
                job=create(client,base+ws+"/jobs",Map.of("name","restart-job","accountId",account,"messageId",message,"audienceId",audience,"enabled",true),201,null);
                run=create(client,base+ws+"/jobs/"+job+"/runs",Map.of("dryRun",true,"reason","restart-test"),202,"restart-test");
                long end=System.nanoTime()+Duration.ofSeconds(20).toNanos();
                boolean settled=false;
                while(System.nanoTime()<end) {
                    var result=json.readTree(get(client,base+ws+"/runs/"+run));
                    if(result.hasNonNull("endedAt")) {assertThat(result.path("state").asText()).isEqualTo("SUCCEEDED");settled=true;break;}
                    Thread.sleep(100);
                }
                assertThat(settled).isTrue();
            }
            // A real connection to this closed, owned random-port Service must fail.
            // No production network interfaces, system sleep or unrelated process is changed.
            org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                    get(client, disconnectedBase + ws + "/runs/" + run))
                    .isInstanceOf(java.io.IOException.class);
            try(var ctx=start()) {
                String base=url(ctx);
                assertThat(create(client,base+ws+"/jobs/"+job+"/runs",Map.of("dryRun",true,"reason","restart-test"),200,"restart-test")).isEqualTo(run);
                var result=json.readTree(get(client,base+ws+"/runs/"+run));
                assertThat(result.path("state").asText()).isEqualTo("SUCCEEDED");
                assertThat(result.at("/counters/succeeded").asInt()).isEqualTo(1);
                assertThat(result.path("dryRun").asBoolean()).isTrue();
                assertThat(result.at("/counters/failed").asInt()).isZero();
                assertThat(result.at("/counters/unknown").asInt()).isZero();
                var items = json.readTree(get(client, base + ws + "/runs/" + run + "/items?limit=1"));
                assertThat(items.path("items").size()).isEqualTo(1);
                assertThat(items.at("/items/0/itemId").asText()).isEqualTo("fixture");
                assertThat(items.at("/items/0/submissionStatus").asText()).isEqualTo("VALIDATED");
                assertThat(items.at("/items/0/deliveryStatus").asText()).isEqualTo("NOT_APPLICABLE");
                assertThat(items.at("/page/hasMore").asBoolean()).isFalse();
                var listed = json.readTree(get(client, base + ws + "/runs?limit=50"));
                assertThat(listed.path("items").size()).isEqualTo(1);
            }
        }
    }
    private String create(HttpClient client,String url,Map<String,?> body,int expected,String key)throws Exception {
        var b=HttpRequest.newBuilder(URI.create(url)).header("Content-Type","application/json").timeout(Duration.ofSeconds(10));
        if(key!=null)b.header("Idempotency-Key",key);
        var response=client.send(b.POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build(),HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(expected);
        return json.readTree(response.body()).path("id").asText();
    }
    private String get(HttpClient client,String url)throws Exception {
        var response=client.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10)).GET().build(),HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);return response.body();
    }
}
