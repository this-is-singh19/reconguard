package io.reconguard.reconciliation.fairness;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** G3.6: a noisy tenant is capped, other tenants are not affected, slots are released. */
class TenantConcurrencyLimiterTest {

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

    private TenantConcurrencyLimiter limiter(int cap, Map<String, Integer> overrides) {
        return new TenantConcurrencyLimiter(registry, cap, Duration.ofMillis(50), overrides);
    }

    @Test
    void tenantAtCapIsThrottledButOthersProceed() {
        TenantConcurrencyLimiter l = limiter(2, Map.of());
        var a1 = l.acquire("noisy");
        var a2 = l.acquire("noisy");

        assertThatThrownBy(() -> l.acquire("noisy")).isInstanceOf(TenantThrottledException.class);
        try (var other = l.acquire("quiet")) {
            assertThat(l.inflight("quiet")).isEqualTo(1);
        }
        assertThat(l.inflight("noisy")).isEqualTo(2);
        assertThat(registry.get(TenantConcurrencyLimiter.METRIC_INFLIGHT).tag("tenant", "noisy").gauge().value())
                .isEqualTo(2.0);
        assertThat(registry.get(TenantConcurrencyLimiter.METRIC_THROTTLED).tag("tenant", "noisy").counter().count())
                .isEqualTo(1.0);

        a1.close();
        try (var again = l.acquire("noisy")) {
            assertThat(l.inflight("noisy")).isEqualTo(2);
        }
        a2.close();
        assertThat(l.inflight("noisy")).isZero();
    }

    @Test
    void perTenantOverrideWins() {
        TenantConcurrencyLimiter l = limiter(1, Map.of("big", 3));
        var p1 = l.acquire("big");
        var p2 = l.acquire("big");
        var p3 = l.acquire("big");
        assertThatThrownBy(() -> l.acquire("big")).isInstanceOf(TenantThrottledException.class);
        p1.close();
        p2.close();
        p3.close();
    }
}
