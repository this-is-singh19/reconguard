package io.reconguard.reconciliation.streams;

import io.reconguard.common.model.TransactionEvent;
import io.reconguard.common.model.TransactionEventType;
import org.apache.kafka.common.serialization.Serdes;
import org.apache.kafka.streams.StreamsBuilder;
import org.apache.kafka.streams.kstream.Consumed;
import org.apache.kafka.streams.kstream.JoinWindows;
import org.apache.kafka.streams.kstream.KStream;
import org.apache.kafka.streams.kstream.Produced;
import org.apache.kafka.streams.kstream.StreamJoined;
import org.springframework.kafka.support.serializer.JsonSerde;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Map;

/**
 * G3.1 (stretch): ORDER x PAYMENT windowed stream-stream join, the alternative to the Postgres pending-legs matcher.
 * Both inputs are the raw topic, keyed {@code tenantId:correlationKey} by the ingestion service, so co-partitioning
 * is free. State lives in RocksDB stores backed by changelog topics; with {@code exactly_once_v2} the join output
 * and state commit atomically. Pure topology (no Spring) so TopologyTestDriver can drive it.
 *
 * <p>Unlike the Postgres matcher this emits only successful pairs. Unmatched legs are not marked FAILED here;
 * see ADR 0034 for what that means for the failure path.
 */
public final class StreamsMatchTopology {

    private StreamsMatchTopology() {
    }

    public static void build(StreamsBuilder builder, String rawTopic, String matchedTopic,
                             Duration timeWindow, Duration grace, BigDecimal maxAmountDifference) {

        JsonSerde<TransactionEvent> eventSerde = new JsonSerde<>(TransactionEvent.class);
        eventSerde.configure(Map.of("spring.json.trusted.packages", "io.reconguard.common.model",
                "spring.json.use.type.headers", false), false);
        JsonSerde<StreamsMatchedPair> pairSerde = new JsonSerde<>(StreamsMatchedPair.class);
        pairSerde.configure(Map.of("spring.json.add.type.headers", false), false);

        // Windows are driven by the event's own timestamp, not the record's log-append time
        KStream<String, TransactionEvent> raw = builder.stream(rawTopic,
                Consumed.with(Serdes.String(), eventSerde)
                        .withTimestampExtractor((record, prev) -> record.value() instanceof TransactionEvent e
                                && e.timestamp() != null ? e.timestamp().toEpochMilli() : record.timestamp()));

        KStream<String, TransactionEvent> orders =
                raw.filter((k, v) -> v != null && v.type() == TransactionEventType.ORDER);
        KStream<String, TransactionEvent> payments =
                raw.filter((k, v) -> v != null && v.type() == TransactionEventType.PAYMENT);

        orders.join(payments,
                        StreamsMatchTopology::pair,
                        JoinWindows.ofTimeDifferenceAndGrace(timeWindow, grace),
                        StreamJoined.with(Serdes.String(), eventSerde, eventSerde)
                                .withName("order-payment")
                                .withStoreName("order-payment-join"))
                .filter((k, p) -> p.currency() != null
                        && p.amountDifference().abs().compareTo(maxAmountDifference) <= 0)
                .to(matchedTopic, Produced.with(Serdes.String(), pairSerde));
    }

    static StreamsMatchedPair pair(TransactionEvent order, TransactionEvent payment) {
        boolean sameCurrency = order.monetaryAmount() != null && payment.monetaryAmount() != null
                && order.monetaryAmount().currency().equals(payment.monetaryAmount().currency());
        if (!sameCurrency) {
            // null currency marks "not a match"; filtered out downstream
            return new StreamsMatchedPair(order.tenantId(), order.effectiveCorrelationKey(), order.transactionId(),
                    payment.transactionId(), null, BigDecimal.ZERO);
        }
        return new StreamsMatchedPair(order.tenantId(), order.effectiveCorrelationKey(), order.transactionId(),
                payment.transactionId(), order.monetaryAmount().currency(),
                order.monetaryAmount().value().subtract(payment.monetaryAmount().value()));
    }
}
