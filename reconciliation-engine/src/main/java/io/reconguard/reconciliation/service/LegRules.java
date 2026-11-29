package io.reconguard.reconciliation.service;

import io.reconguard.common.model.TransactionEventType;

/**
 * G1.6 cardinality rules in one place.
 * <ul>
 *   <li>ORDER and PAYMENT are the core pair: 1:1, or 1:N / N:1 when amounts are split (partial payments).</li>
 *   <li>SETTLEMENT, FEE, REFUND and CHARGEBACK attach to a MATCHED PAYMENT of the same correlation key and
 *       currency, each reducing that payment's residual in a {@code match_groups} row. A reversal that arrives
 *       before its payment is matched stays pending and expires; it is not retried automatically.</li>
 * </ul>
 */
final class LegRules {

    private LegRules() {
    }

    static boolean isCore(TransactionEventType type) {
        return type == TransactionEventType.ORDER || type == TransactionEventType.PAYMENT;
    }

    /** Counterpart side of a core leg. */
    static TransactionEventType opposite(TransactionEventType type) {
        return type == TransactionEventType.ORDER ? TransactionEventType.PAYMENT : TransactionEventType.ORDER;
    }
}
