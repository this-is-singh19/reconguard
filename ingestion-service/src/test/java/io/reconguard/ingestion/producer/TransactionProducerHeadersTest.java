package io.reconguard.ingestion.producer;

import io.reconguard.common.logging.TransactionMdc;
import io.reconguard.common.model.MonetaryAmount;
import io.reconguard.common.model.TransactionEvent;
import io.reconguard.common.model.TransactionEventType;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.MDC;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TransactionProducerHeadersTest {

    @AfterEach
    void clear() {
        MDC.clear();
    }

    @SuppressWarnings("unchecked")
    @Test
    void sendsTenantAndCorrelationHeadersAndTenantOrderKey() {
        KafkaTemplate<String, TransactionEvent> template = mock(KafkaTemplate.class);
        SendResult<String, TransactionEvent> result = new SendResult<>(null,
                new RecordMetadata(new TopicPartition("t", 0), 0, 0, 0, 0, 0));
        when(template.send(any(ProducerRecord.class))).thenReturn(CompletableFuture.completedFuture(result));
        MDC.put(TransactionMdc.CORRELATION_ID, "corr-1");

        TransactionEvent event = new TransactionEvent("tx-1", "tenant-a", "ord-1",
                new MonetaryAmount(new BigDecimal("1.00"), "USD"), TransactionEventType.ORDER, Instant.now());
        new TransactionProducer(template).sendTransactionEvent(event);

        ArgumentCaptor<ProducerRecord<String, TransactionEvent>> captor = ArgumentCaptor.forClass(ProducerRecord.class);
        verify(template).send(captor.capture());
        ProducerRecord<String, TransactionEvent> rec = captor.getValue();
        assertEquals("tenant-a:ord-1", rec.key());
        assertEquals("tenant-a", new String(rec.headers().lastHeader("X-Tenant-Id").value(), StandardCharsets.UTF_8));
        assertEquals("corr-1", new String(rec.headers().lastHeader(TransactionMdc.CORRELATION_HEADER).value(),
                StandardCharsets.UTF_8));
    }

    @SuppressWarnings("unchecked")
    @Test
    void keyUsesCorrelationKeyWhenPresent() {
        KafkaTemplate<String, TransactionEvent> template = mock(KafkaTemplate.class);
        SendResult<String, TransactionEvent> result = new SendResult<>(null,
                new RecordMetadata(new TopicPartition("t", 0), 0, 0, 0, 0, 0));
        when(template.send(any(ProducerRecord.class))).thenReturn(CompletableFuture.completedFuture(result));

        TransactionEvent event = new TransactionEvent("tx-1", "tenant-a", "ord-1",
                new MonetaryAmount(new BigDecimal("1.00"), "USD"), TransactionEventType.PAYMENT, Instant.now())
                .withCorrelationKey("corr-9");
        new TransactionProducer(template).sendTransactionEvent(event);

        ArgumentCaptor<ProducerRecord<String, TransactionEvent>> captor = ArgumentCaptor.forClass(ProducerRecord.class);
        verify(template).send(captor.capture());
        assertEquals("tenant-a:corr-9", captor.getValue().key());
    }
}
