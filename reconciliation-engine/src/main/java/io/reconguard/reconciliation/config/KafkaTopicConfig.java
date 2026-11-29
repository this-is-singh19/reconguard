package io.reconguard.reconciliation.config;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Declares the engine's topics so they exist with explicit partition counts before the first send (A3.3, A3.15).
 * Names come from {@code reconguard.topics.*}; the DLQ name is derived from the raw topic ({@code <raw>.DLQ}).
 * Partition counts (ADR 0010): raw 12, failures 6, DLQ 6. Ingestion declares the raw topic too (same name/count)
 * so start order does not matter. Partition count is one key per order: same-order legs always land on the same partition (A3.4).
 */
@Configuration
public class KafkaTopicConfig {

    @Bean
    public NewTopic rawTransactionsTopic(
            @Value("${reconguard.topics.raw-transactions}") String rawTopic,
            @Value("${reconguard.kafka.raw-partitions:12}") int partitions) {
        return new NewTopic(rawTopic, partitions, (short) 1);
    }

    @Bean
    public NewTopic rawTransactionsDlqTopic(
            @Value("${reconguard.topics.raw-transactions}.DLQ") String dlqTopic,
            @Value("${reconguard.kafka.dlq-partitions:12}") int partitions) {
        return new NewTopic(dlqTopic, partitions, (short) 1);
    }

    @Bean
    public NewTopic failedTransactionsTopic(
            @Value("${reconguard.topics.failed-transactions}") String failuresTopic,
            @Value("${reconguard.kafka.failure-partitions:6}") int partitions) {
        return new NewTopic(failuresTopic, partitions, (short) 1);
    }

    /**
     * The AI worker publishes poison failure events to {@code <failures>.DLQ} on the SAME partition number
     * (FailureKafkaConsumerConfig), so it needs at least as many partitions as the failures topic. With broker
     * auto-create disabled (PC.4) it must be declared here.
     */
    @Bean
    public NewTopic failedTransactionsDlqTopic(
            @Value("${reconguard.topics.failed-transactions}.DLQ") String dlqTopic,
            @Value("${reconguard.kafka.failure-partitions:6}") int partitions) {
        return new NewTopic(dlqTopic, partitions, (short) 1);
    }
}
