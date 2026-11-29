package io.reconguard.reconciliation.streams;

import org.apache.kafka.common.serialization.Serdes;
import org.apache.kafka.streams.StreamsBuilder;
import org.apache.kafka.streams.StreamsConfig;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.kafka.annotation.EnableKafkaStreams;
import org.springframework.kafka.annotation.KafkaStreamsDefaultConfiguration;
import org.springframework.kafka.config.KafkaStreamsConfiguration;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

/**
 * G3.1: wires {@link StreamsMatchTopology}. Off by default; enable with {@code --spring.profiles.active=streams-join}.
 * Runs next to (not instead of) the Postgres matcher: it writes to its own output topic and touches no tables.
 */
@Configuration
@Profile("streams-join")
@EnableKafkaStreams
public class StreamsJoinConfig {

    @Bean(name = KafkaStreamsDefaultConfiguration.DEFAULT_STREAMS_CONFIG_BEAN_NAME)
    public KafkaStreamsConfiguration kafkaStreamsConfiguration(
            @Value("${spring.kafka.bootstrap-servers:localhost:9092}") String bootstrap) {
        Map<String, Object> p = new HashMap<>();
        p.put(StreamsConfig.APPLICATION_ID_CONFIG, "reconguard-streams-join");
        p.put(StreamsConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrap);
        p.put(StreamsConfig.PROCESSING_GUARANTEE_CONFIG, StreamsConfig.EXACTLY_ONCE_V2);
        p.put(StreamsConfig.DEFAULT_KEY_SERDE_CLASS_CONFIG, Serdes.StringSerde.class);
        p.put(StreamsConfig.DEFAULT_VALUE_SERDE_CLASS_CONFIG, Serdes.StringSerde.class);
        return new KafkaStreamsConfiguration(p);
    }

    @Bean
    public StreamsTopologyMarker streamsMatchTopology(StreamsBuilder builder,
            @Value("${reconguard.topics.raw-transactions}") String rawTopic,
            @Value("${reconguard.streams.matched-topic:reconguard.transactions.matched.streams}") String matchedTopic,
            @Value("${reconguard.matching.max-time-window:120s}") Duration window,
            @Value("${reconguard.streams.grace:30s}") Duration grace,
            @Value("${reconguard.matching.max-amount-difference:0.02}") BigDecimal maxDiff) {
        StreamsMatchTopology.build(builder, rawTopic, matchedTopic, window, grace, maxDiff);
        return new StreamsTopologyMarker();
    }

    /** Marker bean so the topology registration runs exactly once. */
    public static final class StreamsTopologyMarker {
    }
}
