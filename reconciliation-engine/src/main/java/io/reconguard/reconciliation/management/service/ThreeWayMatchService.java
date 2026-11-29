package io.reconguard.reconciliation.management.service;

import io.reconguard.reconciliation.domain.MatchGroup;
import io.reconguard.reconciliation.domain.TransactionRecord;
import io.reconguard.reconciliation.management.service.ManagementExceptions.NotFoundException;
import io.reconguard.reconciliation.repository.MatchGroupRepository;
import io.reconguard.reconciliation.repository.TransactionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;

/**
 * G2.4: order, payment and settlement state of one correlation key. Each side is summarised from its legs; the overall
 * status says what is still missing. A payment is settled when its match group (settlement and fee legs attached to
 * the payment, G1.6) is CLOSED.
 */
@Service
public class ThreeWayMatchService {

    public static final String MISSING = "MISSING";

    private static final Set<String> MATCHED_STATES = Set.of("MATCHED", "LATE_MATCHED", "RESOLVED");

    public record LegView(String transactionId, String type, String amount, String currency, String status) {
    }

    public record SideView(String state, List<LegView> legs) {
    }

    public record SettlementView(String state, String paymentAmount, String attachedAmount, String residual,
                                 String groupStatus, List<LegView> legs) {
    }

    /**
     * @param overall FULLY_RECONCILED, AWAITING_SETTLEMENT, SETTLEMENT_RESIDUAL, FAILED or INCOMPLETE
     */
    public record ThreeWayView(String correlationKey, String overall, SideView order, SideView payment,
                               SettlementView settlement) {
    }

    private final TransactionRepository transactions;
    private final MatchGroupRepository groups;

    public ThreeWayMatchService(TransactionRepository transactions, MatchGroupRepository groups) {
        this.transactions = transactions;
        this.groups = groups;
    }

    @Transactional(readOnly = true)
    public ThreeWayView get(String tenantId, String correlationKey) {
        List<TransactionRecord> legs = transactions.findByCorrelation(tenantId, correlationKey);
        if (legs.isEmpty()) {
            throw new NotFoundException("No legs for correlation key " + correlationKey);
        }
        return evaluate(correlationKey, legs, groups.findByTenantIdAndCorrelationKey(tenantId, correlationKey));
    }

    /** Pure function of the legs and groups of one key; no I/O. */
    public static ThreeWayView evaluate(String key, List<TransactionRecord> legs, List<MatchGroup> groups) {
        List<LegView> orders = of(legs, Set.of("ORDER"));
        List<LegView> payments = of(legs, Set.of("PAYMENT"));
        List<LegView> settlements = of(legs, Set.of("SETTLEMENT", "FEE", "REFUND", "CHARGEBACK"));

        String orderState = state(orders);
        String paymentState = state(payments);

        Set<String> paymentIds = new java.util.HashSet<>();
        legs.stream().filter(l -> "PAYMENT".equals(l.getType())).forEach(l -> paymentIds.add(l.getId()));
        MatchGroup group = groups.stream().filter(g -> paymentIds.contains(g.getAnchorTransactionId())).findFirst().orElse(null);

        String settlementState;
        if (settlements.isEmpty()) {
            settlementState = MISSING;
        } else if (group != null && group.isClosed()) {
            settlementState = "SETTLED";
        } else if (group != null) {
            settlementState = "PARTIAL";
        } else {
            settlementState = state(settlements);
        }

        String overall;
        boolean orderPaymentMatched = MATCHED_STATES.contains(orderState) && MATCHED_STATES.contains(paymentState);
        if ("FAILED".equals(orderState) || "FAILED".equals(paymentState) || "FAILED".equals(settlementState)) {
            overall = "FAILED";
        } else if (orderPaymentMatched && "SETTLED".equals(settlementState)) {
            overall = "FULLY_RECONCILED";
        } else if (orderPaymentMatched && "PARTIAL".equals(settlementState)) {
            overall = "SETTLEMENT_RESIDUAL";
        } else if (orderPaymentMatched && MISSING.equals(settlementState)) {
            overall = "AWAITING_SETTLEMENT";
        } else {
            overall = "INCOMPLETE";
        }

        SettlementView settlementView = new SettlementView(settlementState,
                group != null ? plain(group.getAnchorAmount()) : null,
                group != null ? plain(group.getAttachedAmount()) : null,
                group != null ? plain(group.getResidualAmount()) : null,
                group != null ? group.getStatus() : null, settlements);
        return new ThreeWayView(key, overall, new SideView(orderState, orders), new SideView(paymentState, payments),
                settlementView);
    }

    private static List<LegView> of(List<TransactionRecord> legs, Set<String> types) {
        return legs.stream().filter(l -> types.contains(l.getType()))
                .map(l -> new LegView(l.getId(), l.getType(), plain(l.getAmount()), l.getCurrency(), l.getStatus()))
                .toList();
    }

    /** Worst state wins: FAILED, then UNRESOLVED, otherwise the (matched) state of the legs. */
    private static String state(List<LegView> legs) {
        if (legs.isEmpty()) {
            return MISSING;
        }
        if (legs.stream().anyMatch(l -> "FAILED".equals(l.status()))) {
            return "FAILED";
        }
        if (legs.stream().anyMatch(l -> "UNRESOLVED".equals(l.status()))) {
            return "UNRESOLVED";
        }
        return legs.stream().anyMatch(l -> "LATE_MATCHED".equals(l.status())) ? "LATE_MATCHED" : legs.get(0).status();
    }

    private static String plain(BigDecimal value) {
        return value == null ? null : value.toPlainString();
    }
}
