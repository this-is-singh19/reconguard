package io.reconguard.ingestion.config;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * PC.4: declares the raw topic with the same name and partition count as the engine (ADR 0010), so the topic is
 * created correctly whichever service starts first. Broker auto-create is disabled in compose.yaml. Creating an
 * existing topic with the same settings is a no-op.
 */
@Configuration
public class KafkaTopicConfig {

    @Bean
    public NewTopic rawTransactionsTopic(
            @Value("${reconguard.topics.raw-transactions:reconguard.transactions.raw}") String rawTopic,
            @Value("${reconguard.kafka.raw-partitions:12}") int partitions) {
        return new NewTopic(rawTopic, partitions, (short) 1);
    }
}
