package io.reconguard.reconciliation.window;

import io.reconguard.common.model.TransactionEvent;
import io.reconguard.reconciliation.outbox.OutboxService;
import io.reconguard.reconciliation.domain.TransactionRecord;
import io.reconguard.reconciliation.repository.TransactionRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UnresolvedTransactionSweeperTest {

    @Mock
    private TransactionRepository transactionRepository;

    @Mock
    private OutboxService failurePublisher;

    @Mock
    private io.reconguard.reconciliation.repository.ReconciliationFailureRepository failureRepository;

    @Mock
    private io.reconguard.reconciliation.repository.PendingLegRepository pendingLegRepository;

    private WindowUnresolvedTransactionSweeper sweeper;

    @org.junit.jupiter.api.BeforeEach
    void setUp() {
        sweeper = new WindowUnresolvedTransactionSweeper(transactionRepository, failurePublisher, failureRepository, pendingLegRepository,
                new io.reconguard.reconciliation.config.WindowProperties(null, null),
                new io.reconguard.reconciliation.metrics.ReconMetrics(new io.micrometer.core.instrument.simple.SimpleMeterRegistry()),
                mock(org.springframework.transaction.PlatformTransactionManager.class));
    }

    @Test
    @DisplayName("Should transition stale UNRESOLVED records to FAILED and publish failure events")
    void shouldSweepStaleUnresolvedAndEmitEvents() {
        TransactionRecord staleRecord = new TransactionRecord();
        staleRecord.setId("tx-stale-1");
        staleRecord.setTenantId("tenant-acme");
        staleRecord.setOrderId("order-99");
        staleRecord.setAmount(new BigDecimal("200.00"));
        staleRecord.setCurrency("USD");
        staleRecord.setType("ORDER");
        staleRecord.setStatus("UNRESOLVED");
        staleRecord.setEventTimestamp(Instant.now().minusSeconds(600)); // 10 minutes old

        when(transactionRepository.findStaleUnresolved(any(Instant.class), any(Instant.class)))
                .thenReturn(List.of(staleRecord));
        when(transactionRepository.markAsFailed(List.of("tx-stale-1"), "tenant-acme")).thenReturn(1);

        sweeper.sweepStaleUnresolvedTransactions();

        verify(transactionRepository, times(1)).markAsFailed(List.of("tx-stale-1"), "tenant-acme");
        // G1.3: the failed leg leaves pending_legs
        verify(pendingLegRepository).deleteAllByTransactionIds(List.of("tx-stale-1"));

        ArgumentCaptor<TransactionEvent> eventCaptor = ArgumentCaptor.forClass(TransactionEvent.class);
        verify(failurePublisher, times(1)).enqueueFailure(
                eq("tenant-acme"), eventCaptor.capture(), eq("Unmatched window expiration"));

        ArgumentCaptor<io.reconguard.reconciliation.domain.ReconciliationFailure> failureCaptor =
                ArgumentCaptor.forClass(io.reconguard.reconciliation.domain.ReconciliationFailure.class);
        verify(failureRepository).save(failureCaptor.capture());
        io.reconguard.reconciliation.domain.ReconciliationFailure failure = failureCaptor.getValue();
        assertThat(failure.getTenantId()).isEqualTo("tenant-acme");
        assertThat(failure.getTransactionId()).isEqualTo("tx-stale-1");
        assertThat(failure.getOrderId()).isEqualTo("order-99");
        assertThat(failure.isResolved()).isFalse();
        assertThat(failure.getRawPayloadContext()).contains("tx-stale-1");

        TransactionEvent published = eventCaptor.getValue();
        assertThat(published.transactionId()).isEqualTo("tx-stale-1");
        assertThat(published.orderId()).isEqualTo("order-99");
        assertThat(published.monetaryAmount().value()).isEqualByComparingTo("200.00");
        assertThat(published.monetaryAmount().currency()).isEqualTo("USD");
    }

    @Test
    @DisplayName("Should do nothing when no stale records are found")
    void shouldDoNothingWhenNoStaleRecordsFound() {
        when(transactionRepository.findStaleUnresolved(any(Instant.class), any(Instant.class)))
                .thenReturn(List.of());

        sweeper.sweepStaleUnresolvedTransactions();

        verify(transactionRepository, never()).markAsFailed(any(), anyString());
        verify(failurePublisher, never()).enqueueFailure(anyString(), any(), anyString());
        verify(failureRepository, never()).save(any());
    }

    @Test
    @DisplayName("PC.1: a leg that is no longer UNRESOLVED gets no failure row and no event")
    void skipsLegsThatChangedStateConcurrently() {
        TransactionRecord moved = new TransactionRecord();
        moved.setId("tx-moved");
        moved.setTenantId("tenant-acme");
        moved.setOrderId("order-1");
        moved.setAmount(new BigDecimal("10.00"));
        moved.setCurrency("USD");
        moved.setType("ORDER");
        moved.setStatus("UNRESOLVED");
        moved.setEventTimestamp(Instant.now().minusSeconds(600));
        TransactionRecord matchedMeanwhile = new TransactionRecord();
        matchedMeanwhile.setId("tx-moved");
        matchedMeanwhile.setStatus("MATCHED");

        when(transactionRepository.findStaleUnresolved(any(Instant.class), any(Instant.class))).thenReturn(List.of(moved));
        when(transactionRepository.markAsFailed(List.of("tx-moved"), "tenant-acme")).thenReturn(0);
        when(transactionRepository.findAllById(List.of("tx-moved"))).thenReturn(List.of(matchedMeanwhile));

        sweeper.sweepStaleUnresolvedTransactions();

        verify(failurePublisher, never()).enqueueFailure(anyString(), any(), anyString());
        verify(failureRepository, never()).save(any());
        verify(pendingLegRepository, never()).deleteAllByTransactionIds(any());
    }

    @Test
    @DisplayName("A3.12: stale legs of different tenants are failed with one tenant-scoped update each")
    void failsLegsPerTenant() {
        TransactionRecord a = stale("tx-a", "tenant-a");
        TransactionRecord b = stale("tx-b", "tenant-b");
        when(transactionRepository.findStaleUnresolved(any(Instant.class), any(Instant.class))).thenReturn(List.of(a, b));
        when(transactionRepository.markAsFailed(List.of("tx-a"), "tenant-a")).thenReturn(1);
        when(transactionRepository.markAsFailed(List.of("tx-b"), "tenant-b")).thenReturn(1);

        sweeper.sweepStaleUnresolvedTransactions();

        verify(transactionRepository).markAsFailed(List.of("tx-a"), "tenant-a");
        verify(transactionRepository).markAsFailed(List.of("tx-b"), "tenant-b");
        verify(failurePublisher).enqueueFailure(eq("tenant-a"), any(), anyString());
        verify(failurePublisher).enqueueFailure(eq("tenant-b"), any(), anyString());
    }

    private static TransactionRecord stale(String id, String tenant) {
        TransactionRecord r = new TransactionRecord();
        r.setId(id);
        r.setTenantId(tenant);
        r.setOrderId("o-" + id);
        r.setAmount(new BigDecimal("1.00"));
        r.setCurrency("USD");
        r.setType("ORDER");
        r.setStatus("UNRESOLVED");
        r.setEventTimestamp(Instant.now().minusSeconds(600));
        return r;
    }
}
