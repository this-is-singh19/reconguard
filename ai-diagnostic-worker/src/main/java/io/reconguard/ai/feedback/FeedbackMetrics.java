package io.reconguard.ai.feedback;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

/**
 * G4.3: exposes operator-judged quality as gauges, refreshed from suggestion_feedback.
 * {@code reconguard.ai.feedback.acceptance.rate{tenant,tier}} for every tier and
 * {@code reconguard.ai.auto_resolved.precision{tenant}} (= acceptance of AUTO_RESOLVED, the number that must stay near 1).
 * A tier without feedback has no gauge value yet (reported as NaN) rather than a misleading 0 or 1.
 */
@Slf4j
@Component
public class FeedbackMetrics {

    public static final String ACCEPTANCE = "reconguard.ai.feedback.acceptance.rate";
    public static final String AUTO_RESOLVED_PRECISION = "reconguard.ai.auto_resolved.precision";
    public static final String FEEDBACK_COUNT = "reconguard.ai.feedback.count";

    private final FeedbackStatsRepository repository;
    private final MeterRegistry registry;
    private final ConcurrentHashMap<String, AtomicReference<Double>> values = new ConcurrentHashMap<>();

    public FeedbackMetrics(FeedbackStatsRepository repository, MeterRegistry registry) {
        this.repository = repository;
        this.registry = registry;
    }

    @Scheduled(fixedDelayString = "${reconguard.ai.feedback.metrics-interval-ms:60000}")
    public void refresh() {
        try {
            for (FeedbackStatsRepository.TierStat stat : repository.tierStats()) {
                set(ACCEPTANCE, stat.tenantId(), stat.tier(), stat.acceptanceRate());
                set(FEEDBACK_COUNT, stat.tenantId(), stat.tier(), stat.total());
                if ("AUTO_RESOLVED".equals(stat.tier())) {
                    set(AUTO_RESOLVED_PRECISION, stat.tenantId(), null, stat.acceptanceRate());
                }
            }
        } catch (RuntimeException e) {
            log.warn("Feedback metrics refresh failed: {}", e.getMessage());
        }
    }

    private void set(String name, String tenant, String tier, double value) {
        String key = name + "|" + tenant + "|" + tier;
        values.computeIfAbsent(key, k -> {
            AtomicReference<Double> ref = new AtomicReference<>(Double.NaN);
            Gauge.Builder<AtomicReference<Double>> g = Gauge.builder(name, ref, AtomicReference::get).tag("tenant", tenant);
            if (tier != null) {
                g.tag("tier", tier);
            }
            g.register(registry);
            return ref;
        }).set(value);
    }
}
