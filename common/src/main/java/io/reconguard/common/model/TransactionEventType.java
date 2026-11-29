package io.reconguard.common.model;

/**
 * Leg types. ORDER and PAYMENT are the core pair. G1.6 adds the money movements that attach to a payment:
 * SETTLEMENT and FEE (a payment is settled net of fees) and REFUND / CHARGEBACK (reversals).
 */
public enum TransactionEventType {
    ORDER,
    PAYMENT,
    REFUND,
    CHARGEBACK,
    FEE,
    SETTLEMENT
}
