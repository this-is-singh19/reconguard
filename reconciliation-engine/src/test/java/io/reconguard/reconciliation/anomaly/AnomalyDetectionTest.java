package io.reconguard.reconciliation.anomaly;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.reconguard.common.model.MonetaryAmount;
import io.reconguard.common.model.TransactionEvent;
import io.reconguard.common.model.TransactionEventType;
import io.reconguard.reconciliation.audit.AuditService;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class AnomalyDetectionTest {

    private static final Instant T0 = Instant.parse("2026-01-01T00:00:00Z");

    @Test
    void ewmaFlagsSpikeAfterWarmupOnly() {
        var e = new AnomalyDetectors.Ewma(0.3, 4.0, 5);
        for (int i = 0; i < 10; i++) {
            assertThat(e.observe(100 + (i % 2))).isNull();
        }
        assertThat(e.observe(1000)).isNotNull().isGreaterThan(4.0);
    }

    @Test
    void ewmaNoFlagDuringWarmup() {
        var e = new AnomalyDetectors.Ewma(0.3, 4.0, 5);
        assertThat(e.observe(1)).isNull();
        assertThat(e.observe(10000)).isNull();
    }

    @Test
    void mismatchSpike() {
        assertThat(AnomalyDetectors.mismatchSpike(100, 50, 0.05, 3, 0.2, 50)).isTrue();
        assertThat(AnomalyDetectors.mismatchSpike(100, 10, 0.05, 3, 0.2, 50)).isFalse();
        assertThat(AnomalyDetectors.mismatchSpike(100, 30, 0.20, 3, 0.2, 50)).isFalse();
        assertThat(AnomalyDetectors.mismatchSpike(10, 10, 0.0, 3, 0.2, 50)).isFalse();
    }

    @Test
    void burstTriggersAndExpires() {
        var b = new AnomalyDetectors.Burst(Duration.ofSeconds(10), 3);
        assertThat(b.observe(T0)).isEqualTo(-1);
        assertThat(b.observe(T0.plusSeconds(1))).isEqualTo(-1);
        assertThat(b.observe(T0.plusSeconds(2))).isEqualTo(-1);
        assertThat(b.observe(T0.plusSeconds(3))).isEqualTo(4);
        assertThat(b.observe(T0.plusSeconds(60))).isEqualTo(-1);
    }

    @Test
    void nearDuplicateDetectsDifferentTxSameAmount() {
        var d = new AnomalyDetectors.NearDuplicate(Duration.ofMinutes(5), 100);
        assertThat(d.observe("a", new BigDecimal("10.50"), "USD", T0)).isNull();
        assertThat(d.observe("a", new BigDecimal("10.5"), "USD", T0.plusSeconds(1))).isNull();
        assertThat(d.observe("b", new BigDecimal("10.5"), "USD", T0.plusSeconds(2))).isEqualTo("a");
        assertThat(d.observe("c", new BigDecimal("10.5"), "EUR", T0.plusSeconds(3))).isNull();
        assertThat(d.observe("d", new BigDecimal("10.5"), "USD", T0.plus(Duration.ofHours(1)))).isNull();
    }

    @Test
    void serviceRecordsAuditsAndCountsNearDuplicate() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AuditService audit = mock(AuditService.class);
        var reg = new SimpleMeterRegistry();
        var svc = new AnomalyDetectionService(jdbc, audit, reg);
        svc.observe(pay("p1"), T0);
        List<AnomalyEvent> r = svc.observe(pay("p2"), T0.plusSeconds(1));
        assertThat(r).hasSize(1);
        assertThat(r.get(0).kind()).isEqualTo(AnomalyEvent.Kind.NEAR_DUPLICATE_PAYMENT);
        verify(jdbc).update(contains("INSERT INTO anomalies"), eq("t1"), eq("NEAR_DUPLICATE_PAYMENT"), any(), any(), any());
        verify(audit).record(eq("t1"), any(), eq("ANOMALY_DETECTED"), any(), any(), any());
        assertThat(reg.counter(AnomalyDetectionService.METRIC, "tenant", "t1", "kind", "NEAR_DUPLICATE_PAYMENT").count())
                .isEqualTo(1.0);
    }

    @Test
    void serviceFlagsMismatchSpikeAfterCleanBaseline() {
        var svc = new AnomalyDetectionService(mock(JdbcTemplate.class), mock(AuditService.class), new SimpleMeterRegistry());
        for (int i = 0; i < 50; i++) {
            assertThat(svc.observeOutcome("t1", i != 0, T0)).isEmpty();
        }
        List<AnomalyEvent> r = List.of();
        for (int i = 0; i < 50; i++) {
            r = svc.observeOutcome("t1", i % 2 == 0, T0);
        }
        assertThat(r).hasSize(1);
        assertThat(r.get(0).kind()).isEqualTo(AnomalyEvent.Kind.MISMATCH_RATE_SPIKE);
    }

    @Test
    void migrationV28Exists() throws Exception {
        assertThat(Files.readString(Path.of("src/main/resources/db/migration/V28__anomalies.sql")))
                .contains("CREATE TABLE IF NOT EXISTS anomalies");
    }

    private static TransactionEvent pay(String id) {
        return new TransactionEvent(id, "t1", "o-" + id, new MonetaryAmount(new BigDecimal("25.00"), "USD"),
                TransactionEventType.PAYMENT, T0);
    }
}
