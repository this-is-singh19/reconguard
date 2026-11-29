package io.reconguard.reconciliation.consumer;

import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.annotation.DltHandler;
import org.springframework.kafka.annotation.EnableKafka;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.annotation.RetryableTopic;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.*;
import org.springframework.kafka.retrytopic.TopicSuffixingStrategy;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.retry.annotation.Backoff;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * G3.2 without Docker: the same annotation shape as TransactionConsumer on a minimal context against an
 * embedded broker. A failing record is delivered 4 times (1 + 3 retry topics) and then lands on {@code <topic>.DLQ}.
 */
@SpringJUnitConfig
@EmbeddedKafka(partitions = 1, topics = {"g32.raw"})
@DirtiesContext
class RetryTopicEmbeddedKafkaTest {

    static final List<String> deliveries = new CopyOnWriteArrayList<>();
    static final List<String> dead = new CopyOnWriteArrayList<>();

    @Autowired
    KafkaTemplate<String, String> template;

    @Test
    void failingRecordIsRetriedOnRetryTopicsThenDeadLettered() {
        template.send("g32.raw", "k1", "boom");

        await().atMost(30, TimeUnit.SECONDS).until(() -> !dead.isEmpty());
        assertThat(deliveries).hasSize(4);
        assertThat(dead).containsExactly("boom");
    }

    @Configuration
    @EnableKafka
    static class Cfg {

        @Bean
        ProducerFactory<String, String> pf(EmbeddedKafkaBroker broker) {
            Map<String, Object> p = new HashMap<>();
            p.put("bootstrap.servers", broker.getBrokersAsString());
            p.put("key.serializer", StringSerializer.class);
            p.put("value.serializer", StringSerializer.class);
            return new DefaultKafkaProducerFactory<>(p);
        }

        @Bean
        KafkaTemplate<String, String> kafkaTemplate(ProducerFactory<String, String> pf) {
            return new KafkaTemplate<>(pf);
        }

        @Bean
        ConsumerFactory<String, String> cf(EmbeddedKafkaBroker broker) {
            Map<String, Object> p = new HashMap<>();
            p.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, broker.getBrokersAsString());
            p.put(ConsumerConfig.GROUP_ID_CONFIG, "g32");
            p.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
            p.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
            p.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
            return new DefaultKafkaConsumerFactory<>(p);
        }

        @Bean
        ConcurrentKafkaListenerContainerFactory<String, String> kafkaListenerContainerFactory(
                ConsumerFactory<String, String> cf) {
            var f = new ConcurrentKafkaListenerContainerFactory<String, String>();
            f.setConsumerFactory(cf);
            return f;
        }

        @Bean
        KafkaAdmin admin(EmbeddedKafkaBroker broker) {
            return new KafkaAdmin(Map.of("bootstrap.servers", broker.getBrokersAsString()));
        }

        @Bean
        Listener listener() {
            return new Listener();
        }
    }

    static class Listener {
        @RetryableTopic(attempts = "4",
                backoff = @Backoff(delay = 200, multiplier = 2.0, maxDelay = 1000),
                dltTopicSuffix = ".DLQ", retryTopicSuffix = "-retry",
                topicSuffixingStrategy = TopicSuffixingStrategy.SUFFIX_WITH_DELAY_VALUE,
                kafkaTemplate = "kafkaTemplate")
        @KafkaListener(topics = "g32.raw", groupId = "g32")
        public void listen(String value) {
            deliveries.add(value);
            throw new IllegalStateException("fail");
        }

        @DltHandler
        public void dlt(String value) {
            dead.add(value);
        }
    }
}
