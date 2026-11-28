package io.reconguard.reconciliation.config;

import org.junit.jupiter.api.Test;
import org.springframework.core.task.VirtualThreadTaskExecutor;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** 0F.10: the engine's listener factory runs consumers on virtual threads. */
class KafkaConsumerConfigVirtualThreadTest {

    @SuppressWarnings("unchecked")
    @Test
    void listenerFactoryUsesVirtualThreadExecutor() {
        var factory = new KafkaConsumerConfig().transactionEventKafkaListenerContainerFactory(
                mock(ConsumerFactory.class), mock(KafkaTemplate.class));
        assertThat(factory.getContainerProperties().getListenerTaskExecutor())
                .isInstanceOf(VirtualThreadTaskExecutor.class);
    }
}
