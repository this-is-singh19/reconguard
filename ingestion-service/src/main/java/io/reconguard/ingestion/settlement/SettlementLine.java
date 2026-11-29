package io.reconguard.ingestion.settlement;

import io.reconguard.common.model.TransactionEventType;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * G2.4: one line of a bank / processor settlement file. {@code reference} is the line's own id (stable across
 * re-imports of the same file), {@code orderId} links it to the order and payment it settles. {@code type} is
 * SETTLEMENT (money received) or FEE (money withheld).
 */
public record SettlementLine(String reference, String orderId, BigDecimal amount, String currency,
                             Instant valueDate, TransactionEventType type, String gateway) {
}
