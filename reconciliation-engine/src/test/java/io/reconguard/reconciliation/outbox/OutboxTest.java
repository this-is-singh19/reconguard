package io.reconguard.reconciliation.outbox;

import io.reconguard.common.event.TransactionFailureEvent;
import io.reconguard.common.model.MonetaryAmount;
import io.reconguard.common.model.TransactionEvent;
import io.reconguard.common.model.TransactionEventType;
import io.reconguard.reconciliation.consumer.FailurePublisher;
import io.reconguard.reconciliation.domain.OutboxEvent;
import io.reconguard.reconciliation.repository.OutboxEventRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Pageable;
import org.springframework.transaction.PlatformTransactionManager;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** G2.1: outbox write shape and relay semantics (publish, mark, stop on failure, retry later). */
class OutboxTest {

    private OutboxEventRepository repository;
    private FailurePublisher publisher;

    @BeforeEach
    void setUp() {
        repository = mock(OutboxEventRepository.class);
        publisher = mock(FailurePublisher.class);
        when(repository.save(any(OutboxEvent.class))).thenAnswer(i -> i.getArgument(0));
    }

    private static TransactionEvent event(String id) {
        return new TransactionEvent(id, "tenant-a", "order-1",
                new MonetaryAmount(new BigDecimal("12.50"), "USD"), TransactionEventType.PAYMENT,
                Instant.parse("2026-01-01T10:00:00Z"));
    }

    @Test
    @DisplayName("enqueueFailure stores topic, tenant:key, payload and headers; nothing is sent to Kafka")
    void enqueueStoresRow() throws Exception {
        OutboxService service = new OutboxService(repository, "reconguard.transactions.failures");

        OutboxEvent row = service.enqueueFailure("tenant-a", event("tx-1"), "Unmatched window expiration");

        assertThat(row.getTopic()).isEqualTo("reconguard.transactions.failures");
        assertThat(row.getMsgKey()).isEqualTo("tenant-a:order-1");
        assertThat(row.getPublishedAt()).isNull();
        assertThat(row.getEventType()).isEqualTo(OutboxService.FAILURE_EVENT_TYPE);
        TransactionFailureEvent payload = OutboxService.JSON.readValue(row.getPayload(), TransactionFailureEvent.class);
        assertThat(payload.transactionId()).isEqualTo("tx-1");
        assertThat(payload.status()).isEqualTo("FAILED");
        assertThat(payload.eventTimestamp()).isEqualTo(Instant.parse("2026-01-01T10:00:00Z"));
        assertThat(row.getHeaders()).contains("X-Tenant-Id").contains("X-Correlation-Id");
        verify(publisher, never()).publishFailure(anyString(), any(), anyString());
    }

    private OutboxEvent stored(String txId) {
        return new OutboxService(repository, "t").enqueueFailure("tenant-a", event(txId), "r");
    }

    private OutboxRelay relay() {
        return new OutboxRelay(repository, publisher, mock(PlatformTransactionManager.class), 10, Duration.ofDays(7));
    }

    @Test
    @DisplayName("relay publishes unpublished rows in order and stamps published_at")
    void relayPublishes() throws Exception {
        OutboxEvent a = stored("tx-a");
        OutboxEvent b = stored("tx-b");
        when(repository.lockUnpublished(any(Pageable.class))).thenReturn(List.of(a, b));

        int published = relay().relayBatch();

        assertThat(published).isEqualTo(2);
        assertThat(a.getPublishedAt()).isNotNull();
        assertThat(b.getPublishedAt()).isNotNull();
        ArgumentCaptor<TransactionFailureEvent> sent = ArgumentCaptor.forClass(TransactionFailureEvent.class);
        verify(publisher, org.mockito.Mockito.times(2)).sendBlocking(eq("t"), eq("tenant-a:order-1"), sent.capture(),
                any(Map.class), eq("tenant-a"), anyLong(), any(TimeUnit.class));
        assertThat(sent.getAllValues()).extracting(TransactionFailureEvent::transactionId).containsExactly("tx-a", "tx-b");
    }

    @Test
    @DisplayName("a Kafka failure leaves the row unpublished, counts the attempt and stops the batch (key order kept)")
    void relayStopsOnFailureAndRetries() throws Exception {
        OutboxEvent a = stored("tx-a");
        OutboxEvent b = stored("tx-b");
        when(repository.lockUnpublished(any(Pageable.class))).thenReturn(List.of(a, b));
        doThrow(new java.util.concurrent.TimeoutException("broker down")).when(publisher)
                .sendBlocking(anyString(), anyString(), any(), any(), anyString(), anyLong(), any());

        assertThat(relay().relayBatch()).isZero();
        assertThat(a.getPublishedAt()).isNull();
        assertThat(a.getAttempts()).isEqualTo(1);
        assertThat(a.getLastError()).contains("broker down");
        assertThat(b.getAttempts()).isZero();

        // next run, broker back: the same rows go out
        org.mockito.Mockito.reset(publisher);
        List<OutboxEvent> retried = new ArrayList<>(List.of(a, b));
        when(repository.lockUnpublished(any(Pageable.class))).thenReturn(retried);
        assertThat(relay().relayBatch()).isEqualTo(2);
        assertThat(a.getPublishedAt()).isNotNull();
        assertThat(a.getLastError()).isNull();
    }
}
