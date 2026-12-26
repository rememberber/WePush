package com.fangxuele.wepush.next.service.app;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.temporal.ChronoUnit;

/** Aggregate-only operational gauges, sampled once per minute; no recipients or workspace identifiers. */
@Component
final class ProductionMetrics implements MeterBinder {
    record Sample(long backlog, long failed, long unknown, long succeeded, long offline, long sampledAt) {}
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private volatile Sample sample = new Sample(0, 0, 0, 0, 0, 0);
    private volatile boolean valid;
    ProductionMetrics(JdbcTemplate jdbc, Clock clock, Flyway flyway) {
        this.jdbc = jdbc;
        this.clock = clock;
    }
    @Override public void bindTo(MeterRegistry registry) {
        Gauge.builder("wepush.runs.backlog", this, m -> m.sample.backlog()).register(registry);
        Gauge.builder("wepush.items.failed.recent", this, m -> m.sample.failed()).register(registry);
        Gauge.builder("wepush.items.unknown.recent", this, m -> m.sample.unknown()).register(registry);
        Gauge.builder("wepush.items.succeeded.recent", this, m -> m.sample.succeeded()).register(registry);
        Gauge.builder("wepush.agents.offline", this, m -> m.sample.offline()).register(registry);
        Gauge.builder("wepush.metrics.valid", this, m -> m.valid ? 1 : 0).register(registry);
        Gauge.builder("wepush.metrics.sample.epoch.seconds", this, m -> m.sample.sampledAt()).register(registry);
    }
    @Scheduled(fixedDelayString = "${wepush.metrics.sample-interval:PT1M}")
    void sample() {
        try {
            long backlog = jdbc.queryForObject("SELECT COUNT(*) FROM run_instance WHERE status IN ('PENDING','LEASED','RECOVERING','LOST')", Long.class);
            long[] counts = jdbc.queryForObject("""
                    SELECT COALESCE(SUM(failed),0), COALESCE(SUM(unknown_count),0), COALESCE(SUM(succeeded),0)
                    FROM run_instance WHERE dry_run=0 AND created_at>=?
                    """, (rs,n)->new long[]{rs.getLong(1),rs.getLong(2),rs.getLong(3)},
                    clock.instant().minus(1, ChronoUnit.HOURS).toString());
            long offline = jdbc.queryForObject("SELECT COUNT(*) FROM agent_registration WHERE status='OFFLINE'", Long.class);
            sample = new Sample(backlog, counts[0], counts[1], counts[2], offline, clock.instant().getEpochSecond());
            valid = true;
        } catch (RuntimeException unavailable) {
            // Keep last known sample, explicitly mark invalid; alerts must not assume zero.
            valid = false;
        }
    }
}
