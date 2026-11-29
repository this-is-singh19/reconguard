package io.reconguard.reconciliation.consumer;

import io.reconguard.common.model.TransactionEvent;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.annotation.RetryableTopic;
import org.springframework.kafka.retrytopic.TopicSuffixingStrategy;

import static org.assertj.core.api.Assertions.assertThat;

/** G3.2: the raw listener retries through retry topics (non-blocking) and ends on the shared DLQ topic. */
class NonBlockingRetryConfigTest {

    @Test
    void rawListenerUsesRetryTopicsAndSharedDlq() throws Exception {
        RetryableTopic rt = TransactionConsumer.class
                .getMethod("consumeTransaction", TransactionEvent.class, String.class, String.class)
                .getAnnotation(RetryableTopic.class);

        assertThat(rt).isNotNull();
        assertThat(rt.attempts()).isEqualTo("4");
        assertThat(rt.dltTopicSuffix()).isEqualTo(".DLQ");
        assertThat(rt.topicSuffixingStrategy()).isEqualTo(TopicSuffixingStrategy.SUFFIX_WITH_DELAY_VALUE);
        assertThat(rt.backoff().delay()).isEqualTo(1000);
        assertThat(rt.backoff().multiplier()).isEqualTo(4.0);
        assertThat(rt.exclude()).contains(IllegalArgumentException.class, NullPointerException.class);
    }

    @Test
    void dlqRecordReportsSourceTopicNotRetryTopic() {
        assertThat(DeadLetterConsumer.sourceTopic("reconguard.transactions.raw-retry-16000"))
                .isEqualTo("reconguard.transactions.raw");
        assertThat(DeadLetterConsumer.sourceTopic("reconguard.transactions.raw"))
                .isEqualTo("reconguard.transactions.raw");
    }
}
