package io.reconguard.reconciliation.service;

import io.reconguard.common.model.TransactionEvent;
import io.reconguard.common.model.TransactionEventType;
import io.reconguard.reconciliation.domain.InboxMessage;
import io.reconguard.reconciliation.domain.PendingLeg;
import io.reconguard.reconciliation.domain.TransactionRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static io.reconguard.reconciliation.service.MatchingTestKit.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** G1.1 correlation key, G1.2 lifecycle / SLA / late match, G1.4 inbox idempotency. */
class MatchingLifecycleTest {

    private MatchingTestKit kit;

    @BeforeEach
    void setUp() {
        kit = new MatchingTestKit();
    }

    // ---------------------------------------------------------------- G1.1

    @Test
    @DisplayName("G1.1: matching, cache and pending lookups use the correlation key, not the order id")
    void usesCorrelationKeyWhenPresent() {
        TransactionEvent incoming = ev("tx-2", TransactionEventType.PAYMENT, "10.00", T0).withCorrelationKey("corr-7");

        kit.service.reconcile(incoming);

        verify(kit.buffer).getBufferedCounterparty(TENANT, "corr-7", TransactionEventType.ORDER);
        verify(kit.pending).lockCounterparts(TENANT, "corr-7", List.of("ORDER"));
        ArgumentCaptor<PendingLeg> leg = ArgumentCaptor.forClass(PendingLeg.class);
        verify(kit.pending).save(leg.capture());
        assertThat(leg.getValue().getCorrelationKey()).isEqualTo("corr-7");
        ArgumentCaptor<TransactionRecord> rec = ArgumentCaptor.forClass(TransactionRecord.class);
        verify(kit.repo).save(rec.capture());
        assertThat(rec.getValue().getCorrelationKey()).isEqualTo("corr-7");
        assertThat(rec.getValue().getOrderId()).isEqualTo(ORDER);
    }

    @Test
    @DisplayName("G1.1: without a correlation key the order id is the key")
    void defaultsToOrderId() {
        TransactionEvent e = ev("tx-1", TransactionEventType.ORDER, "10.00", T0);
        assertThat(e.effectiveCorrelationKey()).isEqualTo(ORDER);
        assertThat(e.withCorrelationKey("  ").effectiveCorrelationKey()).isEqualTo(ORDER);
    }

    // ---------------------------------------------------------------- G1.2

    @Test
    @DisplayName("G1.2: an unmatched leg expires at now + the gateway SLA, not a fixed window")
    void legExpiryUsesGatewaySla() {
        when(kit.sla.slaFor(eq(TENANT), eq("sepa"), any())).thenReturn(Duration.ofHours(48));
        TransactionEvent incoming = new TransactionEvent("tx-1", TENANT, ORDER,
                ev("x", TransactionEventType.ORDER, "10.00", T0).monetaryAmount(), TransactionEventType.ORDER, T0,
                "sepa", null, null);
        Instant before = Instant.now();

        kit.service.reconcile(incoming);

        ArgumentCaptor<PendingLeg> leg = ArgumentCaptor.forClass(PendingLeg.class);
        verify(kit.pending).save(leg.capture());
        assertThat(leg.getValue().getExpiresAt()).isBetween(before.plus(Duration.ofHours(48)),
                Instant.now().plus(Duration.ofHours(48)));
        ArgumentCaptor<TransactionRecord> rec = ArgumentCaptor.forClass(TransactionRecord.class);
        verify(kit.repo).save(rec.capture());
        assertThat(rec.getValue().getExpiresAt()).isEqualTo(leg.getValue().getExpiresAt());
        assertThat(rec.getValue().getGateway()).isEqualTo("sepa");
    }

    @Test
    @DisplayName("G1.2: a late payment reopens the FAILED order: both LATE_MATCHED, failure resolved, suggestion obsolete")
    void latePaymentClosesFailedOrder() {
        TransactionEvent late = ev("tx-p", TransactionEventType.PAYMENT, "100.00", T0.plusSeconds(30));
        when(kit.repo.findFailedByCorrelation(TENANT, ORDER, List.of("ORDER")))
                .thenReturn(List.of(record("tx-o", TransactionEventType.ORDER, "100.00", "FAILED", T0)));
        when(kit.repo.linkLateMatch(eq("tx-o"), eq("tx-p"), eq(TENANT), any(Instant.class))).thenReturn(1);

        kit.service.reconcile(late);

        ArgumentCaptor<TransactionRecord> rec = ArgumentCaptor.forClass(TransactionRecord.class);
        verify(kit.repo).save(rec.capture());
        assertThat(rec.getValue().getStatus()).isEqualTo("LATE_MATCHED");
        assertThat(rec.getValue().getMatchedWithTransactionId()).isEqualTo("tx-o");
        verify(kit.failures).markResolved(TENANT, "tx-o");
        verify(kit.failures).obsoleteSuggestion(TENANT, "tx-o");
        verify(kit.pending, never()).save(any());
        verify(kit.buffer, never()).bufferEvent(any());
    }

    @Test
    @DisplayName("G1.2: a FAILED leg outside tolerance is not reopened")
    void lateMatchRespectsTolerance() {
        TransactionEvent late = ev("tx-p", TransactionEventType.PAYMENT, "250.00", T0);
        when(kit.repo.findFailedByCorrelation(TENANT, ORDER, List.of("ORDER")))
                .thenReturn(List.of(record("tx-o", TransactionEventType.ORDER, "100.00", "FAILED", T0)));

        kit.service.reconcile(late);

        verify(kit.repo, never()).linkLateMatch(any(), any(), any(), any());
        verify(kit.failures, never()).markResolved(any(), any());
    }

    // ---------------------------------------------------------------- G1.4

    @Test
    @DisplayName("G1.4: a message id already in the inbox is dropped without touching any state")
    void duplicateMessageIsDropped() {
        TransactionEvent e = ev("tx-1", TransactionEventType.ORDER, "10.00", T0).withMessageId("m-1");
        when(kit.inbox.existsById(new InboxMessage.Key(TENANT, "m-1"))).thenReturn(true);

        kit.service.reconcile(e);

        verify(kit.repo, never()).save(any(TransactionRecord.class));
        verify(kit.pending, never()).save(any());
        verify(kit.inbox, never()).save(any());
    }

    @Test
    @DisplayName("G1.4: first delivery records the message id in the inbox")
    void firstDeliveryRecordsInbox() {
        kit.service.reconcile(ev("tx-1", TransactionEventType.ORDER, "10.00", T0).withMessageId("m-1"));

        ArgumentCaptor<InboxMessage> saved = ArgumentCaptor.forClass(InboxMessage.class);
        verify(kit.inbox).save(saved.capture());
        assertThat(saved.getValue().getMessageId()).isEqualTo("m-1");
        assertThat(saved.getValue().getTenantId()).isEqualTo(TENANT);
    }

    @Test
    @DisplayName("G1.4: without a messageId the transaction id is the dedup id (older producers)")
    void messageIdFallsBackToTransactionId() {
        kit.service.reconcile(ev("tx-1", TransactionEventType.ORDER, "10.00", T0));

        ArgumentCaptor<InboxMessage> saved = ArgumentCaptor.forClass(InboxMessage.class);
        verify(kit.inbox).save(saved.capture());
        assertThat(saved.getValue().getMessageId()).isEqualTo("tx-1");
    }

    @Test
    @DisplayName("G1.4: a redelivered leg that is already MATCHED is never reset to UNRESOLVED (new message id, same leg)")
    void terminalLegIsNotReset() {
        when(kit.repo.findById("tx-1")).thenReturn(Optional.of(record("tx-1", TransactionEventType.ORDER, "10.00", "MATCHED", T0)));

        kit.service.reconcile(ev("tx-1", TransactionEventType.ORDER, "10.00", T0).withMessageId("m-new"));

        verify(kit.repo, never()).save(any(TransactionRecord.class));
        verify(kit.pending, never()).save(any());
        verify(kit.inbox, never()).save(any());
    }
}
