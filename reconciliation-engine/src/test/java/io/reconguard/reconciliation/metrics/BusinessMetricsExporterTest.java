package io.reconguard.reconciliation.metrics;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.reconguard.reconciliation.repository.OutboxEventRepository;
import io.reconguard.reconciliation.repository.TransactionRepository;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BusinessMetricsExporterTest {

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final TransactionRepository tx = mock(TransactionRepository.class);
    private final OutboxEventRepository outbox = mock(OutboxEventRepository.class);
    private final BusinessMetricsExporter exporter = new BusinessMetricsExporter(tx, outbox, new ReconMetrics(registry));

    private double atRisk(String tenant, String ccy) {
        return registry.get(ReconMetrics.AMOUNT_AT_RISK).tag("tenant", tenant).tag("currency", ccy).gauge().value();
    }

    @Test
    void publishesAmountAtRiskAndResetsDrainedSeries() {
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        when(tx.amountAtRisk()).thenReturn(List.<Object[]>of(
                new Object[]{"t1", "USD", new BigDecimal("125.50")},
                new Object[]{"t2", "EUR", new BigDecimal("10")}));
        when(outbox.oldestUnpublishedCreatedAt()).thenReturn(now.minusSeconds(42));
        when(outbox.countByPublishedAtIsNull()).thenReturn(7L);

        exporter.refreshOnce(now);

        assertThat(atRisk("t1", "USD")).isEqualTo(125.50);
        assertThat(atRisk("t2", "EUR")).isEqualTo(10.0);
        assertThat(registry.get(ReconMetrics.OUTBOX_LAG).gauge().value()).isEqualTo(42.0);
        assertThat(registry.get(ReconMetrics.OUTBOX_PENDING).gauge().value()).isEqualTo(7.0);

        when(tx.amountAtRisk()).thenReturn(List.<Object[]>of(new Object[]{"t1", "USD", new BigDecimal("5")}));
        when(outbox.oldestUnpublishedCreatedAt()).thenReturn(null);
        when(outbox.countByPublishedAtIsNull()).thenReturn(0L);
        exporter.refreshOnce(now);

        assertThat(atRisk("t1", "USD")).isEqualTo(5.0);
        assertThat(atRisk("t2", "EUR")).isZero();
        assertThat(registry.get(ReconMetrics.OUTBOX_LAG).gauge().value()).isZero();
    }
}
