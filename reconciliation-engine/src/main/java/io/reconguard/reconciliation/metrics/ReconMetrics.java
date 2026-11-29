package io.reconguard.reconciliation.metrics;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Engine meters (PC.7). Naming per ADR 0013: prefix {@code reconguard.}, tenant tag {@code tenant},
 * never a transaction/order/issue id tag.
 */
@Component
public class ReconMetrics {

    public static final String IDEMPOTENCY_DUPLICATES = "reconguard.recon.idempotency.duplicates";
    public static final String DLQ_PERSISTED = "reconguard.recon.dlq.persisted";
    public static final String DLQ_DEPTH = "reconguard.recon.dlq.depth";
    public static final String SWEEP_OUTCOME = "reconguard.recon.sweeper.outcomes";
    public static final String SWEEP_DURATION = "reconguard.recon.sweeper.duration";
    public static final String FAILURE_PUBLISHED = "reconguard.recon.failures.published";
    public static final String WINDOW_BUFFER_LOOKUPS = "reconguard.recon.window.buffer.lookups";
    public static final String LEG_AGE_AT_MATCH = "reconguard.recon.leg.age.at.match";

    private final MeterRegistry registry;

    public ReconMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    public void idempotencyDuplicate(String tenantId) {
        registry.counter(IDEMPOTENCY_DUPLICATES, "tenant", tag(tenantId)).increment();
    }

    /** G3.4: number of dead letters waiting for an operator (status DEAD), all tenants. */
    public void registerDlqDepth(java.util.function.Supplier<Number> depth) {
        io.micrometer.core.instrument.Gauge.builder(DLQ_DEPTH, depth)
                .description("Dead-letter events waiting for re-drive or discard")
                .register(registry);
    }

    public void dlqPersisted(String tenantId) {
        registry.counter(DLQ_PERSISTED, "tenant", tag(tenantId)).increment();
    }

    /** outcome: failed (marked FAILED) | skipped (changed state concurrently) | error. */
    public void sweepOutcome(String outcome, long count) {
        if (count > 0) {
            registry.counter(SWEEP_OUTCOME, "outcome", outcome).increment(count);
        }
    }

    public void sweepDuration(Duration d) {
        Timer.builder(SWEEP_DURATION).description("Duration of one unresolved-leg sweep")
                .register(registry).record(d);
    }

    public void failurePublished(String tenantId, boolean success) {
        registry.counter(FAILURE_PUBLISHED, "tenant", tag(tenantId), "result", success ? "success" : "error")
                .increment();
    }

    public void windowBufferLookup(String tenantId, boolean hit) {
        registry.counter(WINDOW_BUFFER_LOOKUPS, "tenant", tag(tenantId), "result", hit ? "hit" : "miss")
                .increment();
    }

    /** Age of the older leg when the pair is matched. */
    public void legAgeAtMatch(String tenantId, Duration age) {
        Timer.builder(LEG_AGE_AT_MATCH).description("Age of the earlier leg when its counterpart arrived")
                .tag("tenant", tag(tenantId))
                .publishPercentileHistogram()
                .register(registry)
                .record(age.isNegative() ? Duration.ZERO : age);
    }

    private static String tag(String tenantId) {
        return tenantId != null ? tenantId : "unknown";
    }
}
