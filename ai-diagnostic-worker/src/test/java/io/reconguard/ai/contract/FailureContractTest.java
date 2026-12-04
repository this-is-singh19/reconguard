package io.reconguard.ai.contract;

import io.reconguard.ai.config.FailureKafkaConsumerConfig;
import io.reconguard.common.event.TransactionFailureEvent;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.apache.kafka.common.serialization.Deserializer;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * G6.4 consumer half of engine -> AI worker. The golden fixture is byte-identical to the one the engine's
 * KafkaContractTest checks its producer output against; keep both in sync.
 */
class FailureContractTest {

    private static final String TOPIC = "reconguard.transactions.failures";

    private static Deserializer<TransactionFailureEvent> deserializer() {
        FailureKafkaConsumerConfig cfg = new FailureKafkaConsumerConfig();
        ReflectionTestUtils.setField(cfg, "bootstrapServers", "localhost:9092");
        ReflectionTestUtils.setField(cfg, "groupId", "g");
        ReflectionTestUtils.setField(cfg, "failuresTopic", TOPIC);
        return cfg.failureConsumerFactory().getValueDeserializer();
    }

    private static byte[] golden() throws Exception {
        try (var in = FailureContractTest.class.getResourceAsStream("/contracts/transaction-failure-event.v1.json")) {
            return in.readAllBytes();
        }
    }

    @Test
    void readsGoldenFailureEventAndIgnoresProducerTypeHeader() throws Exception {
        try (Deserializer<TransactionFailureEvent> d = deserializer()) {
            TransactionFailureEvent e = d.deserialize(TOPIC,
                    new RecordHeaders().add("__TypeId__", "some.other.Type".getBytes(StandardCharsets.UTF_8)), golden());
            assertThat(e.transactionId()).isEqualTo("tx-1");
            assertThat(e.tenantId()).isEqualTo("tenant-a");
            assertThat(e.orderId()).isEqualTo("order-7");
            assertThat(e.amount()).isEqualByComparingTo("12.50");
            assertThat(e.currency()).isEqualTo("USD");
            assertThat(e.status()).isEqualTo("FAILED");
            assertThat(e.failureReason()).isEqualTo("Unmatched window expiration");
            assertThat(e.eventTimestamp()).isEqualTo(Instant.parse("2026-01-01T10:00:00Z"));
            assertThat(e.gateway()).isEqualTo("stripe");
            assertThat(e.errorCode()).isNull();
            assertThat(e.region()).isEqualTo("EU");
        }
    }

    @Test
    void readsOlderPayloadWithoutOptionalFields() throws Exception {
        String old = "{\"transactionId\":\"t\",\"tenantId\":\"x\",\"orderId\":\"o\",\"amount\":1,\"currency\":\"USD\","
                + "\"status\":\"FAILED\",\"failureReason\":\"r\",\"eventTimestamp\":\"2026-01-01T10:00:00Z\"}";
        try (Deserializer<TransactionFailureEvent> d = deserializer()) {
            TransactionFailureEvent e = d.deserialize(TOPIC, old.getBytes(StandardCharsets.UTF_8));
            assertThat(e.gateway()).isNull();
            assertThat(e.region()).isNull();
        }
    }
}
