package io.reconguard.reconciliation.service;

import io.reconguard.common.model.TransactionEvent;
import io.reconguard.common.model.TransactionEventType;
import io.reconguard.reconciliation.domain.MatchGroup;
import io.reconguard.reconciliation.domain.TransactionRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static io.reconguard.reconciliation.service.MatchingTestKit.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** G1.6: 1:N, N:1, settlement/fee and reversal legs via match groups. */
class MatchingCardinalityTest {

    private MatchingTestKit kit;

    @BeforeEach
    void setUp() {
        kit = new MatchingTestKit();
    }

    private MatchGroup lastGroup() {
        ArgumentCaptor<MatchGroup> captor = ArgumentCaptor.forClass(MatchGroup.class);
        verify(kit.groups).save(captor.capture());
        return captor.getValue();
    }

    @Test
    @DisplayName("1:N: a partial payment attaches to the larger pending order; group stays OPEN with the residual")
    void partialPaymentOpensGroup() {
        when(kit.pending.lockCounterparts(TENANT, ORDER, List.of("ORDER")))
                .thenReturn(List.of(pendingLeg("tx-o", TransactionEventType.ORDER, "100.00", T0)));

        kit.service.reconcile(ev("tx-p1", TransactionEventType.PAYMENT, "40.00", T0));

        MatchGroup g = lastGroup();
        assertThat(g.getAnchorTransactionId()).isEqualTo("tx-o");
        assertThat(g.getResidualAmount()).isEqualByComparingTo("60.00");
        assertThat(g.getStatus()).isEqualTo(MatchGroup.OPEN);
        ArgumentCaptor<TransactionRecord> rec = ArgumentCaptor.forClass(TransactionRecord.class);
        verify(kit.repo).save(rec.capture());
        assertThat(rec.getValue().getStatus()).isEqualTo("MATCHED");
        assertThat(rec.getValue().getMatchGroupId()).isEqualTo(g.getId());
        // the anchor order is still waiting for the rest
        verify(kit.repo, never()).linkToGroup(any(), any(), any(), any(), any());
        verify(kit.pending, never()).claim(eq("tx-o"), any());
    }

    @Test
    @DisplayName("1:N: the last partial closes the group and matches the anchor order")
    void lastPartialClosesGroupAndMatchesAnchor() {
        MatchGroup open = MatchGroup.builder().id(UUID.randomUUID()).tenantId(TENANT).correlationKey(ORDER)
                .anchorTransactionId("tx-o").currency("USD").anchorAmount(new BigDecimal("100.00"))
                .attachedAmount(new BigDecimal("40.00")).residualAmount(new BigDecimal("60.00"))
                .status(MatchGroup.OPEN).createdAt(Instant.now()).build();
        when(kit.groups.findByTenantIdAndAnchorTransactionId(TENANT, "tx-o")).thenReturn(Optional.of(open));
        when(kit.pending.lockCounterparts(TENANT, ORDER, List.of("ORDER")))
                .thenReturn(List.of(pendingLeg("tx-o", TransactionEventType.ORDER, "100.00", T0)));
        when(kit.repo.linkToGroup(eq("tx-o"), eq("tx-p2"), eq(open.getId()), eq(TENANT), any(Instant.class))).thenReturn(1);

        kit.service.reconcile(ev("tx-p2", TransactionEventType.PAYMENT, "60.00", T0));

        assertThat(lastGroup().getStatus()).isEqualTo(MatchGroup.CLOSED);
        assertThat(open.getResidualAmount()).isEqualByComparingTo("0");
        verify(kit.pending).claim("tx-o", TENANT);
        verify(kit.repo).linkToGroup(eq("tx-o"), eq("tx-p2"), eq(open.getId()), eq(TENANT), any(Instant.class));
    }

    @Test
    @DisplayName("1:N: a partial that exceeds the remaining residual is not attached")
    void partialBeyondResidualIsRejected() {
        MatchGroup open = MatchGroup.builder().id(UUID.randomUUID()).tenantId(TENANT).correlationKey(ORDER)
                .anchorTransactionId("tx-o").currency("USD").anchorAmount(new BigDecimal("100.00"))
                .attachedAmount(new BigDecimal("80.00")).residualAmount(new BigDecimal("20.00"))
                .status(MatchGroup.OPEN).createdAt(Instant.now()).build();
        when(kit.groups.findByTenantIdAndAnchorTransactionId(TENANT, "tx-o")).thenReturn(Optional.of(open));
        when(kit.pending.lockCounterparts(TENANT, ORDER, List.of("ORDER")))
                .thenReturn(List.of(pendingLeg("tx-o", TransactionEventType.ORDER, "100.00", T0)));

        kit.service.reconcile(ev("tx-p3", TransactionEventType.PAYMENT, "50.00", T0));

        verify(kit.groups, never()).save(any());
        ArgumentCaptor<TransactionRecord> rec = ArgumentCaptor.forClass(TransactionRecord.class);
        verify(kit.repo).save(rec.capture());
        assertThat(rec.getValue().getStatus()).isEqualTo("UNRESOLVED");
    }

    @Test
    @DisplayName("N:1: two pending payments that sum to the incoming order are matched into one closed group")
    void manyPaymentsOneOrder() {
        when(kit.pending.lockCounterparts(TENANT, ORDER, List.of("PAYMENT"))).thenReturn(List.of(
                pendingLeg("tx-p1", TransactionEventType.PAYMENT, "40.00", T0),
                pendingLeg("tx-p2", TransactionEventType.PAYMENT, "60.00", T0)));
        when(kit.repo.linkToGroup(any(), eq("tx-o"), any(), eq(TENANT), any(Instant.class))).thenReturn(1);

        kit.service.reconcile(ev("tx-o", TransactionEventType.ORDER, "100.00", T0));

        MatchGroup g = lastGroup();
        assertThat(g.getAnchorTransactionId()).isEqualTo("tx-o");
        assertThat(g.getStatus()).isEqualTo(MatchGroup.CLOSED);
        assertThat(g.getAttachedAmount()).isEqualByComparingTo("100.00");
        verify(kit.repo).linkToGroup(eq("tx-p1"), eq("tx-o"), eq(g.getId()), eq(TENANT), any(Instant.class));
        verify(kit.repo).linkToGroup(eq("tx-p2"), eq("tx-o"), eq(g.getId()), eq(TENANT), any(Instant.class));
        verify(kit.pending).claim("tx-p1", TENANT);
        verify(kit.pending).claim("tx-p2", TENANT);
    }

    @Test
    @DisplayName("N:1: pending payments that do not sum to the order leave it pending")
    void sumMismatchStaysPending() {
        when(kit.pending.lockCounterparts(TENANT, ORDER, List.of("PAYMENT"))).thenReturn(List.of(
                pendingLeg("tx-p1", TransactionEventType.PAYMENT, "40.00", T0),
                pendingLeg("tx-p2", TransactionEventType.PAYMENT, "50.00", T0)));

        kit.service.reconcile(ev("tx-o", TransactionEventType.ORDER, "100.00", T0));

        verify(kit.groups, never()).save(any());
        verify(kit.pending).save(any());
    }

    @Test
    @DisplayName("Settlement + fee close the residual of a MATCHED payment")
    void settlementAndFeeCloseGroup() {
        TransactionRecord payment = record("tx-p", TransactionEventType.PAYMENT, "100.00", "MATCHED", T0);
        when(kit.repo.findAnchors(TENANT, ORDER, List.of("PAYMENT"), List.of("MATCHED"))).thenReturn(List.of(payment));

        kit.service.reconcile(ev("tx-s", TransactionEventType.SETTLEMENT, "97.00", T0));
        ArgumentCaptor<MatchGroup> captor = ArgumentCaptor.forClass(MatchGroup.class);
        verify(kit.groups).save(captor.capture());
        MatchGroup g = captor.getValue();
        assertThat(g.getResidualAmount()).isEqualByComparingTo("3.00");
        assertThat(g.getStatus()).isEqualTo(MatchGroup.OPEN);

        when(kit.groups.findByTenantIdAndAnchorTransactionId(TENANT, "tx-p")).thenReturn(Optional.of(g));
        kit.service.reconcile(ev("tx-f", TransactionEventType.FEE, "3.00", T0));

        assertThat(g.getStatus()).isEqualTo(MatchGroup.CLOSED);
        // attach-type legs never touch pending legs
        verify(kit.pending, never()).save(any());
    }

    @Test
    @DisplayName("A refund larger than the payment's remaining residual is rejected and stays pending")
    void oversizedRefundRejected() {
        TransactionRecord payment = record("tx-p", TransactionEventType.PAYMENT, "100.00", "MATCHED", T0);
        MatchGroup closed = MatchGroup.builder().id(UUID.randomUUID()).tenantId(TENANT).correlationKey(ORDER)
                .anchorTransactionId("tx-p").currency("USD").anchorAmount(new BigDecimal("100.00"))
                .attachedAmount(new BigDecimal("100.00")).residualAmount(BigDecimal.ZERO)
                .status(MatchGroup.CLOSED).createdAt(Instant.now()).build();
        when(kit.repo.findAnchors(TENANT, ORDER, List.of("PAYMENT"), List.of("MATCHED"))).thenReturn(List.of(payment));
        when(kit.groups.findByTenantIdAndAnchorTransactionId(TENANT, "tx-p")).thenReturn(Optional.of(closed));

        kit.service.reconcile(ev("tx-r", TransactionEventType.REFUND, "10.00", T0));

        verify(kit.groups, never()).save(any());
        ArgumentCaptor<TransactionRecord> rec = ArgumentCaptor.forClass(TransactionRecord.class);
        verify(kit.repo).save(rec.capture());
        assertThat(rec.getValue().getStatus()).isEqualTo("UNRESOLVED");
        verify(kit.pending).save(any());
    }

    @Test
    @DisplayName("A refund within the residual attaches to the payment and is MATCHED")
    void refundAttaches() {
        TransactionRecord payment = record("tx-p", TransactionEventType.PAYMENT, "100.00", "MATCHED", T0);
        when(kit.repo.findAnchors(TENANT, ORDER, List.of("PAYMENT"), List.of("MATCHED"))).thenReturn(List.of(payment));

        TransactionEvent refund = ev("tx-r", TransactionEventType.REFUND, "25.00", T0.plusSeconds(86_400));
        kit.service.reconcile(refund);

        MatchGroup g = lastGroup();
        assertThat(g.getResidualAmount()).isEqualByComparingTo("75.00");
        ArgumentCaptor<TransactionRecord> rec = ArgumentCaptor.forClass(TransactionRecord.class);
        verify(kit.repo).save(rec.capture());
        assertThat(rec.getValue().getStatus()).isEqualTo("MATCHED");
        assertThat(rec.getValue().getType()).isEqualTo("REFUND");
    }
}
