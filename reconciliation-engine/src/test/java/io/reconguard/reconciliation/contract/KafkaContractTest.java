package io.reconguard.reconciliation.contract;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.reconguard.common.event.TransactionFailureEvent;
import io.reconguard.common.model.MonetaryAmount;
import io.reconguard.common.model.TransactionEvent;
import io.reconguard.common.model.TransactionEventType;
import io.reconguard.reconciliation.config.KafkaConsumerConfig;
import io.reconguard.reconciliation.consumer.FailurePublisher;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.apache.kafka.common.serialization.Deserializer;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.autoconfigure.kafka.KafkaProperties;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.kafka.support.SendResult;
import org.springframework.kafka.support.serializer.JsonSerializer;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Arrays;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * G6.4 contract tests, no broker. Producer side = the real JsonSerializer (as configured in ingestion/engine yml);
 * consumer side = the deserializer built by the real consumer factory beans. Golden JSON fixtures pin the wire format.
 */
class KafkaContractTest {

    private static final String RAW = "reconguard.transactions.raw";
    private static final String FAILURES = "reconguard.transactions.failures";
    private final ObjectMapper mapper = new ObjectMapper();

    private static String fixture(String name) throws IOException {
        try (var in = KafkaContractTest.class.getResourceAsStream("/contracts/" + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).trim();
        }
    }

    private static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] serialize(String topic, Object value) {
        try (JsonSerializer<Object> s = new JsonSerializer<>()) {
            return s.serialize(topic, value);
        }
    }

    private static Deserializer<TransactionEvent> engineDeserializer() {
        ConsumerFactory<String, TransactionEvent> cf =
                new KafkaConsumerConfig().transactionEventConsumerFactory(new KafkaProperties());
        return cf.getValueDeserializer();
    }

    private static TransactionEvent sample() {
        return new TransactionEvent("tx-1", "tenant-a", "order-7",
                new MonetaryAmount(new BigDecimal("12.50"), "USD"), TransactionEventType.PAYMENT,
                Instant.parse("2026-01-01T10:00:00Z"), "stripe", null, "EU", "m-1", "c-1");
    }

    private static Set<String> recordFields(Class<?> r) {
        return new TreeSet<>(Arrays.stream(r.getRecordComponents()).map(c -> c.getName()).toList());
    }

    private static Set<String> jsonFields(JsonNode n) {
        Set<String> s = new TreeSet<>();
        n.fieldNames().forEachRemaining(s::add);
        return s;
    }

    // ---- ingestion -> engine ----

    @Test
    void ingestionToEngine_producerOutputMatchesGoldenAndEngineReadsIt() throws Exception {
        byte[] wire = serialize(RAW, sample());
        assertThat(mapper.readTree(wire)).isEqualTo(mapper.readTree(fixture("transaction-event.v1.json")));
        try (Deserializer<TransactionEvent> d = engineDeserializer()) {
            assertThat(d.deserialize(RAW, wire)).isEqualTo(sample());
        }
    }

    @Test
    void engineReadsGoldenAndLegacyPayloads() throws Exception {
        try (Deserializer<TransactionEvent> d = engineDeserializer()) {
            assertThat(d.deserialize(RAW, bytes(fixture("transaction-event.v1.json")))).isEqualTo(sample());

            TransactionEvent legacy = d.deserialize(RAW, bytes(fixture("transaction-event.legacy.json")));
            assertThat(legacy.messageId()).isNull();
            assertThat(legacy.correlationKey()).isNull();
            assertThat(legacy.effectiveCorrelationKey()).isEqualTo("order-7");
        }
    }

    @Test
    void goldenFixturesCoverEveryRecordField() throws Exception {
        assertThat(jsonFields(mapper.readTree(fixture("transaction-event.v1.json"))))
                .isEqualTo(recordFields(TransactionEvent.class));
        assertThat(jsonFields(mapper.readTree(fixture("transaction-failure-event.v1.json"))))
                .isEqualTo(recordFields(TransactionFailureEvent.class));
    }

    // ---- engine -> AI worker ----

    @Test
    @SuppressWarnings("unchecked")
    void engineToAiWorker_publisherOutputMatchesGoldenAndAiWorkerReadsIt() throws Exception {
        KafkaTemplate<String, Object> template = mock(KafkaTemplate.class);
        when(template.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.<SendResult<String, Object>>completedFuture(null));
        new FailurePublisher(template, FAILURES).publishFailure("tenant-a", sample(), "Unmatched window expiration");
        ArgumentCaptor<ProducerRecord<String, Object>> sent = ArgumentCaptor.forClass(ProducerRecord.class);
        verify(template).send(sent.capture());
        assertThat(sent.getValue().key()).isEqualTo("tenant-a:c-1");

        byte[] wire = serialize(FAILURES, sent.getValue().value());
        assertThat(mapper.readTree(wire)).isEqualTo(mapper.readTree(fixture("transaction-failure-event.v1.json")));

        // consumer half: ai-diagnostic-worker FailureContractTest reads the identical golden fixture
    }

    // ---- DLQ ----

    @Test
    void dlqRecordKeepsOriginalPayloadReadableByDeadLetterConsumer() throws Exception {
        // DeadLetterPublishingRecoverer republishes the original value bytes unchanged, so the DLQ listener's
        // (engine) deserializer must read the same golden payload.
        try (Deserializer<TransactionEvent> d = engineDeserializer()) {
            assertThat(d.deserialize(RAW + KafkaConsumerConfig.DLQ_SUFFIX, bytes(fixture("transaction-event.v1.json"))))
                    .isEqualTo(sample());
        }
        assertThat(KafkaConsumerConfig.DLQ_SUFFIX).isEqualTo(".DLQ");
    }

    @Test
    void dlqHeaderNamesMatchWhatDeadLetterConsumerReads() throws Exception {
        String src = Files.readString(Path.of(
                "src/main/java/io/reconguard/reconciliation/consumer/DeadLetterConsumer.java"));
        assertThat(src).contains(KafkaHeaders.DLT_ORIGINAL_TOPIC)
                .contains(KafkaHeaders.DLT_EXCEPTION_MESSAGE)
                .contains(KafkaHeaders.DLT_EXCEPTION_STACKTRACE);
    }
}
