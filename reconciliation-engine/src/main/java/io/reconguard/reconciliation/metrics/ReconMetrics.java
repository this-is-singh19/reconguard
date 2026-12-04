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

    public static final String AMOUNT_AT_RISK = "reconguard.recon.amount.at_risk";
    public static final String OUTBOX_LAG = "reconguard.recon.outbox.lag.seconds";
    public static final String OUTBOX_PENDING = "reconguard.recon.outbox.pending";

    private final MeterRegistry registry;
    private final java.util.concurrent.ConcurrentMap<String, java.util.concurrent.atomic.AtomicReference<Double>> atRisk =
            new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.concurrent.atomic.AtomicReference<Double> outboxLag = new java.util.concurrent.atomic.AtomicReference<>(0d);
    private final java.util.concurrent.atomic.AtomicReference<Double> outboxPending = new java.util.concurrent.atomic.AtomicReference<>(0d);

    public ReconMetrics(MeterRegistry registry) {
        this.registry = registry;
        io.micrometer.core.instrument.Gauge.builder(OUTBOX_LAG, outboxLag, r -> r.get())
                .description("Age in seconds of the oldest unpublished outbox row (0 when drained)")
                .baseUnit("seconds").register(registry);
        io.micrometer.core.instrument.Gauge.builder(OUTBOX_PENDING, outboxPending, r -> r.get())
                .description("Unpublished outbox rows").register(registry);
    }

    /**
     * G5.5: value of legs still open (UNRESOLVED/FAILED) per tenant+currency. Series absent from {@code current}
     * are reset to 0 so a drained tenant does not keep a stale value.
     */
    public void updateAmountAtRisk(java.util.Map<String, java.math.BigDecimal> current) {
        atRisk.forEach((k, ref) -> { if (!current.containsKey(k)) ref.set(0d); });
        current.forEach((k, v) -> {
            var ref = atRisk.computeIfAbsent(k, key -> {
                var r = new java.util.concurrent.atomic.AtomicReference<Double>(0d);
                int i = key.indexOf('|');
                io.micrometer.core.instrument.Gauge.builder(AMOUNT_AT_RISK, r, x -> x.get())
                        .description("Sum of unmatched (UNRESOLVED/FAILED) transaction value")
                        .tag("tenant", key.substring(0, i)).tag("currency", key.substring(i + 1))
                        .register(registry);
                return r;
            });
            ref.set(v.doubleValue());
        });
    }

    public static String atRiskKey(String tenantId, String currency) {
        return tag(tenantId) + "|" + (currency != null ? currency : "unknown");
    }

    public void updateOutbox(long pending, Duration oldestAge) {
        outboxPending.set((double) pending);
        outboxLag.set(oldestAge == null || oldestAge.isNegative() ? 0d : oldestAge.toMillis() / 1000.0);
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
                .serviceLevelObjectives(Duration.ofSeconds(30), Duration.ofSeconds(60), Duration.ofSeconds(120))
                .register(registry)
                .record(age.isNegative() ? Duration.ZERO : age);
    }

    private static String tag(String tenantId) {
        return tenantId != null ? tenantId : "unknown";
    }
}
