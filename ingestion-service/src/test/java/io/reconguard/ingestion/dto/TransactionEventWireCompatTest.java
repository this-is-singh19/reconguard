package io.reconguard.ingestion.dto;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import io.reconguard.common.model.TransactionEvent;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** G1.1 / G1.4: the new optional fields do not break older JSON, and survive a round trip. */
class TransactionEventWireCompatTest {

    private final ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());

    @Test
    void olderJsonWithoutNewFieldsStillDeserializes() throws Exception {
        String json = "{\"transactionId\":\"tx-1\",\"tenantId\":\"t1\",\"orderId\":\"o1\","
                + "\"monetaryAmount\":{\"value\":1.00,\"currency\":\"USD\"},\"type\":\"PAYMENT\","
                + "\"timestamp\":\"2026-01-01T00:00:00Z\"}";
        TransactionEvent e = mapper.readValue(json, TransactionEvent.class);
        assertNull(e.messageId());
        assertNull(e.correlationKey());
        assertEquals("o1", e.effectiveCorrelationKey());
    }

    @Test
    void newFieldsRoundTripAndDerivedGettersAreNotSerialized() throws Exception {
        String json = "{\"transactionId\":\"tx-1\",\"tenantId\":\"t1\",\"orderId\":\"o1\","
                + "\"monetaryAmount\":{\"value\":1.00,\"currency\":\"USD\"},\"type\":\"REFUND\","
                + "\"timestamp\":\"2026-01-01T00:00:00Z\",\"messageId\":\"m-1\",\"correlationKey\":\"c-1\"}";
        TransactionEvent e = mapper.readValue(json, TransactionEvent.class);
        assertEquals("m-1", e.messageId());
        assertEquals("c-1", e.correlationKey());
        String out = mapper.writeValueAsString(e);
        assertTrue(out.contains("\"correlationKey\":\"c-1\""));
        assertTrue(!out.contains("effectiveCorrelationKey"));
    }
}
