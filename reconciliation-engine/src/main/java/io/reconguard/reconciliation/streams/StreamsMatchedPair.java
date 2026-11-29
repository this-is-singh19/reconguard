package io.reconguard.reconciliation.streams;

import java.math.BigDecimal;

/** G3.1: output of the Kafka Streams windowed join: one ORDER leg paired with one PAYMENT leg. */
public record StreamsMatchedPair(
        String tenantId,
        String correlationKey,
        String orderTransactionId,
        String paymentTransactionId,
        String currency,
        BigDecimal amountDifference) {
}
