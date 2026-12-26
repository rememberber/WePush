package com.fangxuele.wepush.next.service.app;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import static org.assertj.core.api.Assertions.assertThat;

class ProductionMetricsTest {
    @TempDir Path root;
    @Test void samplesAggregateCountsAndMarksDatabaseFailuresInvalid() {
        JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource("jdbc:sqlite:"+root.resolve("aggregate-only.db")));
        jdbc.execute("CREATE TABLE run_instance(status TEXT,dry_run INTEGER,created_at TEXT,failed INTEGER,unknown_count INTEGER,succeeded INTEGER)");
        jdbc.execute("CREATE TABLE agent_registration(status TEXT)");
        jdbc.update("INSERT INTO run_instance VALUES ('PARTIAL',0,'2026-01-01T00:30:00Z',2,3,5)");
        jdbc.update("INSERT INTO run_instance VALUES ('PARTIAL',1,'2026-01-01T00:30:00Z',10,10,10)");
        jdbc.update("INSERT INTO run_instance VALUES ('PARTIAL',0,'2025-12-31T22:30:00Z',50,50,50)");
        jdbc.update("INSERT INTO run_instance VALUES ('PENDING',1,'2026-01-01T00:30:00Z',0,0,0)");
        jdbc.update("INSERT INTO run_instance VALUES ('RECOVERING',1,'2026-01-01T00:30:00Z',0,0,0)");
        jdbc.update("INSERT INTO agent_registration VALUES ('OFFLINE'),('ONLINE')");
        ProductionMetrics metrics = new ProductionMetrics(jdbc, Clock.fixed(Instant.parse("2026-01-01T01:00:00Z"), ZoneOffset.UTC), null);
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        try {
            metrics.bindTo(registry);
            assertThat(registry.get("wepush.metrics.valid").gauge().value()).isZero();
            metrics.sample();
            assertThat(registry.get("wepush.runs.backlog").gauge().value()).isEqualTo(2);
            assertThat(registry.get("wepush.items.failed.recent").gauge().value()).isEqualTo(2);
            assertThat(registry.get("wepush.items.unknown.recent").gauge().value()).isEqualTo(3);
            assertThat(registry.get("wepush.items.succeeded.recent").gauge().value()).isEqualTo(5);
            assertThat(registry.get("wepush.agents.offline").gauge().value()).isEqualTo(1);
            assertThat(registry.get("wepush.metrics.valid").gauge().value()).isEqualTo(1);
            jdbc.execute("DROP TABLE agent_registration");
            metrics.sample();
            assertThat(registry.get("wepush.metrics.valid").gauge().value()).isZero();
            assertThat(registry.get("wepush.items.unknown.recent").gauge().value()).isEqualTo(3);
        } finally { registry.close(); }
    }
}
