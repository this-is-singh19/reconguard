package io.reconguard.reconciliation.service;

import io.reconguard.common.model.TransactionEvent;
import io.reconguard.common.model.TransactionEventType;
import io.reconguard.reconciliation.domain.PendingLeg;
import io.reconguard.reconciliation.domain.TransactionRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static io.reconguard.reconciliation.service.MatchingTestKit.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 1:1 matching, tolerances, tenant safety (A3.5, A3.12) on the G1.3 pending_legs flow. */
class MatchingEngineServiceTest {

    private MatchingTestKit kit;

    @BeforeEach
    void setUp() {
        kit = new MatchingTestKit();
    }

    @Test
    @DisplayName("Cache hit: counterpart is claimed in pending_legs, linked, and the incoming leg is saved MATCHED")
    void shouldMatchWhenCounterpartyInWindowBuffer() {
        TransactionEvent incoming = ev("tx-2", TransactionEventType.PAYMENT, "100.01", T0.plusSeconds(10));
        when(kit.buffer.getBufferedCounterparty(TENANT, ORDER, TransactionEventType.ORDER))
                .thenReturn(ev("tx-1", TransactionEventType.ORDER, "100.00", T0));
        when(kit.repo.linkAndMatch(eq("tx-1"), eq("tx-2"), eq(TENANT), any(Instant.class))).thenReturn(1);

        kit.service.reconcile(incoming);

        verify(kit.pending).claim("tx-1", TENANT);
        verify(kit.buffer).removeEvent(TENANT, ORDER, TransactionEventType.ORDER);
        ArgumentCaptor<TransactionRecord> saved = ArgumentCaptor.forClass(TransactionRecord.class);
        verify(kit.repo).save(saved.capture());
        assertThat(saved.getValue().getStatus()).isEqualTo("MATCHED");
        assertThat(saved.getValue().getMatchedWithTransactionId()).isEqualTo("tx-1");
    }

    @Test
    @DisplayName("Redis cache empty: the counterpart is found in pending_legs (Postgres is the source of truth)")
    void shouldMatchWhenCounterpartyInDatabase() {
        TransactionEvent incoming = ev("tx-2", TransactionEventType.PAYMENT, "100.00", T0);
        when(kit.pending.lockCounterparts(TENANT, ORDER, List.of("ORDER")))
                .thenReturn(List.of(pendingLeg("tx-1", TransactionEventType.ORDER, "100.01", T0)));
        when(kit.repo.linkAndMatch(eq("tx-1"), eq("tx-2"), eq(TENANT), any(Instant.class))).thenReturn(1);

        kit.service.reconcile(incoming);

        verify(kit.repo).linkAndMatch(eq("tx-1"), eq("tx-2"), eq(TENANT), any(Instant.class));
        verify(kit.buffer).removeEvent(TENANT, ORDER, TransactionEventType.ORDER);
        verify(kit.buffer, never()).bufferEvent(any());
    }

    @Test
    @DisplayName("A counterpart claimed by someone else (claim returns 0) is not matched; the leg stays pending")
    void lostClaimMeansNoMatch() {
        TransactionEvent incoming = ev("tx-2", TransactionEventType.PAYMENT, "100.00", T0);
        when(kit.pending.lockCounterparts(TENANT, ORDER, List.of("ORDER")))
                .thenReturn(List.of(pendingLeg("tx-1", TransactionEventType.ORDER, "100.00", T0)));
        when(kit.pending.claim("tx-1", TENANT)).thenReturn(0);

        kit.service.reconcile(incoming);

        verify(kit.repo, never()).linkAndMatch(any(), any(), any(), any());
        verify(kit.buffer).bufferEvent(incoming);
    }

    @Test
    @DisplayName("Out-of-tolerance amount: leg saved UNRESOLVED, pending_legs row written, cached")
    void shouldRejectMatchWhenAmountExceedsTolerance() {
        TransactionEvent incoming = ev("tx-2", TransactionEventType.PAYMENT, "105.00", T0);
        when(kit.buffer.getBufferedCounterparty(TENANT, ORDER, TransactionEventType.ORDER))
                .thenReturn(ev("tx-1", TransactionEventType.ORDER, "100.00", T0));

        kit.service.reconcile(incoming);

        verify(kit.repo, never()).linkAndMatch(any(), any(), any(), any());
        ArgumentCaptor<TransactionRecord> saved = ArgumentCaptor.forClass(TransactionRecord.class);
        verify(kit.repo).save(saved.capture());
        assertThat(saved.getValue().getStatus()).isEqualTo("UNRESOLVED");
        ArgumentCaptor<PendingLeg> leg = ArgumentCaptor.forClass(PendingLeg.class);
        verify(kit.pending).save(leg.capture());
        assertThat(leg.getValue().getTransactionId()).isEqualTo("tx-2");
        assertThat(leg.getValue().getCorrelationKey()).isEqualTo(ORDER);
        verify(kit.buffer).bufferEvent(incoming);
    }

    @Test
    @DisplayName("Timestamp difference beyond 120 s: not matched")
    void shouldRejectMatchWhenTimestampExceedsTolerance() {
        TransactionEvent incoming = ev("tx-2", TransactionEventType.PAYMENT, "100.00", T0.plusSeconds(300));
        when(kit.buffer.getBufferedCounterparty(TENANT, ORDER, TransactionEventType.ORDER))
                .thenReturn(ev("tx-1", TransactionEventType.ORDER, "100.00", T0));

        kit.service.reconcile(incoming);

        verify(kit.repo).save(any(TransactionRecord.class));
        verify(kit.buffer).bufferEvent(incoming);
    }

    @Test
    @DisplayName("A3.12: a transaction id owned by another tenant is rejected, never overwritten")
    void shouldRejectTransactionIdOwnedByAnotherTenant() {
        TransactionEvent incoming = ev("tx-9", TransactionEventType.PAYMENT, "100.00", T0);
        TransactionRecord foreign = TransactionRecord.builder()
                .id("tx-9").tenantId("other-tenant").orderId("o-x").amount(new BigDecimal("1.0000"))
                .currency("USD").type("ORDER").status("UNRESOLVED").eventTimestamp(T0).build();
        when(kit.repo.findById("tx-9")).thenReturn(Optional.of(foreign));

        assertThatThrownBy(() -> kit.service.reconcile(incoming)).isInstanceOf(IllegalArgumentException.class);
        verify(kit.repo, never()).save(any(TransactionRecord.class));
        verify(kit.pending, never()).save(any());
    }

    @Test
    @DisplayName("A3.5: with several pending legs, the one that matches within tolerance is chosen")
    void shouldPickMatchingCounterpartAmongSeveralPendingLegs() {
        TransactionEvent incoming = ev("tx-2", TransactionEventType.PAYMENT, "100.00", T0);
        when(kit.pending.lockCounterparts(TENANT, ORDER, List.of("ORDER"))).thenReturn(List.of(
                pendingLeg("tx-old", TransactionEventType.ORDER, "55.00", T0),
                pendingLeg("tx-1", TransactionEventType.ORDER, "100.00", T0)));
        when(kit.repo.linkAndMatch(eq("tx-1"), eq("tx-2"), eq(TENANT), any(Instant.class))).thenReturn(1);

        kit.service.reconcile(incoming);

        verify(kit.repo).linkAndMatch(eq("tx-1"), eq("tx-2"), eq(TENANT), any(Instant.class));
        verify(kit.repo, never()).linkAndMatch(eq("tx-old"), any(), any(), any());
    }

    @Test
    @DisplayName("A claimed counterpart that cannot be linked (state changed) rolls the transaction back")
    void failedLinkThrows() {
        TransactionEvent incoming = ev("tx-2", TransactionEventType.PAYMENT, "100.00", T0);
        when(kit.pending.lockCounterparts(TENANT, ORDER, List.of("ORDER")))
                .thenReturn(List.of(pendingLeg("tx-1", TransactionEventType.ORDER, "100.00", T0)));
        when(kit.repo.linkAndMatch(any(), any(), any(), any())).thenReturn(0);

        assertThatThrownBy(() -> kit.service.reconcile(incoming)).isInstanceOf(IllegalStateException.class);
        verify(kit.repo, times(1)).save(any(TransactionRecord.class));
    }
}
