package io.reconguard.reconciliation.management;

import io.reconguard.reconciliation.domain.MatchGroup;
import io.reconguard.reconciliation.domain.TransactionRecord;
import io.reconguard.reconciliation.management.service.ThreeWayMatchService;
import io.reconguard.reconciliation.management.service.ThreeWayMatchService.ThreeWayView;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** G2.4: leg states and overall status of a three-way match. */
class ThreeWayMatchServiceTest {

    private static TransactionRecord leg(String id, String type, String amount, String status) {
        return TransactionRecord.builder().id(id).tenantId("t").orderId("o1").correlationKey("o1")
                .amount(new BigDecimal(amount)).currency("USD").type(type).status(status)
                .eventTimestamp(Instant.parse("2026-03-01T00:00:00Z")).build();
    }

    private static MatchGroup group(String anchor, String attached, String residual, String status) {
        return MatchGroup.builder().id(UUID.randomUUID()).tenantId("t").correlationKey("o1").anchorTransactionId(anchor)
                .currency("USD").anchorAmount(new BigDecimal("100.00")).attachedAmount(new BigDecimal(attached))
                .residualAmount(new BigDecimal(residual)).status(status).createdAt(Instant.now()).build();
    }

    private static ThreeWayView eval(List<TransactionRecord> legs, List<MatchGroup> groups) {
        return ThreeWayMatchService.evaluate("o1", legs, groups);
    }

    @Test
    void orderAndPaymentMatchedWithoutSettlementAwaitsSettlement() {
        ThreeWayView v = eval(List.of(leg("o", "ORDER", "100.00", "MATCHED"), leg("p", "PAYMENT", "100.00", "MATCHED")), List.of());
        assertThat(v.overall()).isEqualTo("AWAITING_SETTLEMENT");
        assertThat(v.order().state()).isEqualTo("MATCHED");
        assertThat(v.payment().state()).isEqualTo("MATCHED");
        assertThat(v.settlement().state()).isEqualTo("MISSING");
    }

    @Test
    void settlementAndFeeClosingTheGroupIsFullyReconciled() {
        ThreeWayView v = eval(List.of(leg("o", "ORDER", "100.00", "MATCHED"), leg("p", "PAYMENT", "100.00", "MATCHED"),
                        leg("s", "SETTLEMENT", "97.00", "MATCHED"), leg("f", "FEE", "3.00", "MATCHED")),
                List.of(group("p", "100.00", "0.00", "CLOSED")));
        assertThat(v.overall()).isEqualTo("FULLY_RECONCILED");
        assertThat(v.settlement().state()).isEqualTo("SETTLED");
        assertThat(v.settlement().legs()).hasSize(2);
        assertThat(v.settlement().residual()).isEqualTo("0.00");
    }

    @Test
    void shortSettlementLeavesResidual() {
        ThreeWayView v = eval(List.of(leg("o", "ORDER", "100.00", "MATCHED"), leg("p", "PAYMENT", "100.00", "MATCHED"),
                        leg("s", "SETTLEMENT", "90.00", "MATCHED")),
                List.of(group("p", "90.00", "10.00", "OPEN")));
        assertThat(v.overall()).isEqualTo("SETTLEMENT_RESIDUAL");
        assertThat(v.settlement().state()).isEqualTo("PARTIAL");
        assertThat(v.settlement().residual()).isEqualTo("10.00");
    }

    @Test
    void failedLegMakesOverallFailed() {
        assertThat(eval(List.of(leg("o", "ORDER", "100.00", "FAILED")), List.of()).overall()).isEqualTo("FAILED");
        ThreeWayView onlyOrder = eval(List.of(leg("o", "ORDER", "100.00", "UNRESOLVED")), List.of());
        assertThat(onlyOrder.overall()).isEqualTo("INCOMPLETE");
        assertThat(onlyOrder.payment().state()).isEqualTo("MISSING");
    }

    @Test
    void lateMatchedCountsAsMatched() {
        ThreeWayView v = eval(List.of(leg("o", "ORDER", "100.00", "LATE_MATCHED"), leg("p", "PAYMENT", "100.00", "LATE_MATCHED")), List.of());
        assertThat(v.overall()).isEqualTo("AWAITING_SETTLEMENT");
        assertThat(v.order().state()).isEqualTo("LATE_MATCHED");
    }

    @Test
    void settlementPendingBeforePaymentMatchedIsIncomplete() {
        ThreeWayView v = eval(List.of(leg("o", "ORDER", "100.00", "UNRESOLVED"), leg("s", "SETTLEMENT", "97.00", "UNRESOLVED")), List.of());
        assertThat(v.overall()).isEqualTo("INCOMPLETE");
        assertThat(v.settlement().state()).isEqualTo("UNRESOLVED");
    }
}
