package io.reconguard.reconciliation.streams;

import io.reconguard.common.model.MonetaryAmount;
import io.reconguard.common.model.TransactionEvent;
import io.reconguard.common.model.TransactionEventType;
import org.apache.kafka.common.serialization.Serdes;
import org.apache.kafka.streams.StreamsBuilder;
import org.apache.kafka.streams.StreamsConfig;
import org.apache.kafka.streams.TestInputTopic;
import org.apache.kafka.streams.TestOutputTopic;
import org.apache.kafka.streams.TopologyTestDriver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.support.serializer.JsonSerde;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;

class StreamsMatchTopologyTest {

    private static final Instant T0 = Instant.parse("2026-01-01T00:00:00Z");

    private TopologyTestDriver driver;
    private TestInputTopic<String, TransactionEvent> in;
    private TestOutputTopic<String, StreamsMatchedPair> out;

    @BeforeEach
    void setUp() {
        StreamsBuilder b = new StreamsBuilder();
        StreamsMatchTopology.build(b, "raw", "matched", Duration.ofSeconds(120), Duration.ofSeconds(30),
                new BigDecimal("0.02"));
        Properties p = new Properties();
        p.put(StreamsConfig.APPLICATION_ID_CONFIG, "test");
        p.put(StreamsConfig.BOOTSTRAP_SERVERS_CONFIG, "dummy:1234");
        driver = new TopologyTestDriver(b.build(), p);

        JsonSerde<TransactionEvent> evSerde = new JsonSerde<>(TransactionEvent.class);
        JsonSerde<StreamsMatchedPair> pairSerde = new JsonSerde<>(StreamsMatchedPair.class);
        pairSerde.configure(Map.of("spring.json.trusted.packages", "*",
                "spring.json.use.type.headers", false), false);
        in = driver.createInputTopic("raw", Serdes.String().serializer(), evSerde.serializer());
        out = driver.createOutputTopic("matched", Serdes.String().deserializer(), pairSerde.deserializer());
    }

    @AfterEach
    void tearDown() {
        driver.close();
    }

    private static TransactionEvent ev(String id, TransactionEventType type, String amount, String ccy, int secs) {
        return new TransactionEvent(id, "t1", "o1", new MonetaryAmount(new BigDecimal(amount), ccy), type,
                T0.plusSeconds(secs));
    }

    @Test
    void pairsOrderAndPaymentWithinWindowAndTolerance() {
        in.pipeInput("t1:o1", ev("ord", TransactionEventType.ORDER, "10.00", "USD", 0));
        in.pipeInput("t1:o1", ev("pay", TransactionEventType.PAYMENT, "10.01", "USD", 60));
        StreamsMatchedPair pair = out.readValue();
        assertThat(pair.orderTransactionId()).isEqualTo("ord");
        assertThat(pair.paymentTransactionId()).isEqualTo("pay");
        assertThat(out.isEmpty()).isTrue();
    }

    @Test
    void doesNotPairOutsideWindow() {
        in.pipeInput("t1:o1", ev("ord", TransactionEventType.ORDER, "10.00", "USD", 0));
        in.pipeInput("t1:o1", ev("pay", TransactionEventType.PAYMENT, "10.00", "USD", 400));
        assertThat(out.isEmpty()).isTrue();
    }

    @Test
    void doesNotPairOnAmountOrCurrencyMismatch() {
        in.pipeInput("t1:o1", ev("ord", TransactionEventType.ORDER, "10.00", "USD", 0));
        in.pipeInput("t1:o1", ev("pay1", TransactionEventType.PAYMENT, "10.50", "USD", 10));
        in.pipeInput("t1:o1", ev("pay2", TransactionEventType.PAYMENT, "10.00", "EUR", 20));
        assertThat(out.isEmpty()).isTrue();
    }
}
