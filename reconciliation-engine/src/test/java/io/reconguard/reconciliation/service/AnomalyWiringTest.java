package io.reconguard.reconciliation.service;

import io.reconguard.common.model.TransactionEventType;
import io.reconguard.reconciliation.anomaly.AnomalyDetectionService;
import io.reconguard.reconciliation.anomaly.AnomalyProperties;
import io.reconguard.reconciliation.domain.TransactionRecord;
import io.reconguard.reconciliation.metrics.ReconMetrics;
import io.reconguard.reconciliation.repository.PendingLegRepository;
import io.reconguard.reconciliation.repository.ReconciliationFailureRepository;
import io.reconguard.reconciliation.repository.TransactionRepository;
import io.reconguard.reconciliation.config.WindowProperties;
import io.reconguard.reconciliation.outbox.OutboxService;
import io.reconguard.reconciliation.window.WindowUnresolvedTransactionSweeper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static io.reconguard.reconciliation.service.MatchingTestKit.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** G4.5: the anomaly guard sees match outcomes (engine) and failures (sweeper) and never blocks them. */
class AnomalyWiringTest {

    @Test
    void matchedLegReportsMatchedOutcomeAndUnresolvedDoesNot() {
        var kit = new MatchingTestKit();
        var guard = mock(AnomalyDetectionService.class);
        kit.service.setAnomalyGuard(guard);
        when(kit.buffer.getBufferedCounterparty(TENANT, ORDER, TransactionEventType.ORDER))
                .thenReturn(ev("tx-1", TransactionEventType.ORDER, "100.00", T0));
        when(kit.repo.linkAndMatch(eq("tx-1"), eq("tx-2"), eq(TENANT), any(Instant.class))).thenReturn(1);

        kit.service.reconcile(ev("tx-2", TransactionEventType.PAYMENT, "100.00", T0.plusSeconds(5)));
        verify(guard).observeOutcome(eq(TENANT), eq(true), any(Instant.class));

        // second leg: buffer now empty (mock still returns tx-1), so use a fresh kit state for the unresolved case
        kit = new MatchingTestKit();
        kit.service.setAnomalyGuard(guard);
        kit.service.reconcile(ev("tx-9",TransactionEventType.PAYMENT, "100.00", T0.plusSeconds(5)));
        verify(guard, never()).observeOutcome(anyString(), eq(false), any());
    }

    @Test
    void guardFailureNeverBlocksMatching() {
        var kit = new MatchingTestKit();
        var guard = mock(AnomalyDetectionService.class);
        doThrow(new IllegalStateException("boom")).when(guard).observeOutcome(any(), anyOrTrue(), any());
        kit.service.setAnomalyGuard(guard);
        when(kit.buffer.getBufferedCounterparty(TENANT, ORDER, TransactionEventType.ORDER))
                .thenReturn(ev("tx-1", TransactionEventType.ORDER, "100.00", T0));
        when(kit.repo.linkAndMatch(eq("tx-1"), eq("tx-2"), eq(TENANT), any(Instant.class))).thenReturn(1);

        kit.service.reconcile(ev("tx-2", TransactionEventType.PAYMENT, "100.00", T0.plusSeconds(5)));

        verify(guard).observeOutcome(eq(TENANT), eq(true), any(Instant.class));
    }

    private static boolean anyOrTrue() {
        return org.mockito.ArgumentMatchers.anyBoolean();
    }

    @Test
    void sweeperReportsUnmatchedOutcomePerFailedLeg() {
        var txRepo = mock(TransactionRepository.class);
        var sweeper = new WindowUnresolvedTransactionSweeper(txRepo, mock(OutboxService.class),
                mock(ReconciliationFailureRepository.class), mock(PendingLegRepository.class),
                new WindowProperties(null, null), new ReconMetrics(new SimpleMeterRegistry()),
                mock(PlatformTransactionManager.class));
        var guard = mock(AnomalyDetectionService.class);
        sweeper.setAnomalyGuard(guard);
        TransactionRecord stale = new TransactionRecord();
        stale.setId("tx-s");
        stale.setTenantId("tenant-acme");
        stale.setOrderId("o-1");
        stale.setAmount(new BigDecimal("5.00"));
        stale.setCurrency("USD");
        stale.setType("ORDER");
        stale.setStatus("UNRESOLVED");
        stale.setEventTimestamp(Instant.now().minusSeconds(900));
        when(txRepo.findStaleUnresolved(any(Instant.class), any(Instant.class))).thenReturn(List.of(stale));
        when(txRepo.markAsFailed(List.of("tx-s"), "tenant-acme")).thenReturn(1);

        sweeper.sweepStaleUnresolvedTransactions();

        verify(guard).observeOutcome(eq("tenant-acme"), eq(false), any(Instant.class));
    }

    @Test
    void propertiesDefaultAndValidate() {
        var d = AnomalyProperties.defaults();
        assertThat(d.burstMax()).isEqualTo(500);
        assertThat(d.burstWindow()).isEqualTo(Duration.ofSeconds(10));
        assertThat(d.windowOutcomes()).isEqualTo(50L);
        assertThat(d.spikeFactor()).isEqualTo(3.0);
        assertThat(d.minRate()).isEqualTo(0.2);
        assertThatThrownBy(() -> new AnomalyProperties(null, 0, null, null, null, null, null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
