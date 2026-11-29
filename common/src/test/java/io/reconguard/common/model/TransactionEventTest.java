package io.reconguard.common.model;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TransactionEventTest {

    private static TransactionEvent event() {
        return new TransactionEvent("tx-1", "t1", "ord-1", new MonetaryAmount(new BigDecimal("1.00"), "USD"),
                TransactionEventType.ORDER, Instant.parse("2026-01-01T00:00:00Z"));
    }

    @Test
    void correlationKeyDefaultsToOrderId() {
        assertEquals("ord-1", event().effectiveCorrelationKey());
        assertEquals("c-1", event().withCorrelationKey("c-1").effectiveCorrelationKey());
        assertEquals("ord-1", event().withCorrelationKey(" ").effectiveCorrelationKey());
    }

    @Test
    void messageIdDefaultsToTransactionId() {
        assertEquals("tx-1", event().effectiveMessageId());
        assertEquals("m-1", event().withMessageId("m-1").effectiveMessageId());
    }

    @Test
    void newTypesExist() {
        assertEquals(6, TransactionEventType.values().length);
        assertEquals(TransactionEventType.REFUND, TransactionEventType.valueOf("REFUND"));
    }
}
