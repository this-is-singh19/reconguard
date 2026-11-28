package io.reconguard.reconciliation.metrics;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class ReconMetricsTest {

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final ReconMetrics metrics = new ReconMetrics(registry);

    @Test
    void countersUseTenantTagAndReconguardPrefix() {
        metrics.idempotencyDuplicate("t1");
        metrics.dlqPersisted("t1");
        metrics.failurePublished("t1", true);
        metrics.failurePublished("t1", false);
        metrics.windowBufferLookup("t1", true);
        metrics.windowBufferLookup("t1", false);
        metrics.sweepOutcome("failed", 3);
        metrics.sweepOutcome("failed", 0);

        assertThat(registry.get(ReconMetrics.IDEMPOTENCY_DUPLICATES).tag("tenant", "t1").counter().count()).isEqualTo(1);
        assertThat(registry.get(ReconMetrics.DLQ_PERSISTED).tag("tenant", "t1").counter().count()).isEqualTo(1);
        assertThat(registry.get(ReconMetrics.FAILURE_PUBLISHED).tag("result", "error").counter().count()).isEqualTo(1);
        assertThat(registry.get(ReconMetrics.WINDOW_BUFFER_LOOKUPS).tag("result", "hit").counter().count()).isEqualTo(1);
        assertThat(registry.get(ReconMetrics.WINDOW_BUFFER_LOOKUPS).tag("result", "miss").counter().count()).isEqualTo(1);
        assertThat(registry.get(ReconMetrics.SWEEP_OUTCOME).tag("outcome", "failed").counter().count()).isEqualTo(3);
    }

    @Test
    void timersRecordAndAllMetersFollowNamingConvention() {
        metrics.sweepDuration(Duration.ofMillis(50));
        metrics.legAgeAtMatch("t1", Duration.ofSeconds(30));
        metrics.legAgeAtMatch("t1", Duration.ofSeconds(-5));

        assertThat(registry.get(ReconMetrics.SWEEP_DURATION).timer().count()).isEqualTo(1);
        assertThat(registry.get(ReconMetrics.LEG_AGE_AT_MATCH).tag("tenant", "t1").timer().count()).isEqualTo(2);
        assertThat(registry.getMeters()).allSatisfy(m -> {
            assertThat(m.getId().getName()).startsWith("reconguard.");
            assertThat(m.getId().getTags()).extracting(t -> t.getKey())
                    .doesNotContain("tenant_id", "transactionId", "orderId", "issueId");
        });
    }
}
