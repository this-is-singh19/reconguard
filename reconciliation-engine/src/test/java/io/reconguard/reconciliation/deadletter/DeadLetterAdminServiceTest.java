package io.reconguard.reconciliation.deadletter;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.reconguard.common.model.MonetaryAmount;
import io.reconguard.common.model.TransactionEvent;
import io.reconguard.common.model.TransactionEventType;
import io.reconguard.reconciliation.domain.DeadLetterEvent;
import io.reconguard.reconciliation.management.service.ManagementExceptions.ConflictException;
import io.reconguard.reconciliation.management.service.ManagementExceptions.NotFoundException;
import io.reconguard.reconciliation.metrics.ReconMetrics;
import io.reconguard.reconciliation.repository.DeadLetterEventRepository;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** G3.4: re-drive and discard are tenant-scoped, single-shot, and publish with a fresh message id. */
class DeadLetterAdminServiceTest {

    private final ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule())
            .disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private DeadLetterEventRepository repo;
    private KafkaTemplate<String, Object> kafka;
    private SimpleMeterRegistry registry;
    private DeadLetterAdminService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        repo = mock(DeadLetterEventRepository.class);
        kafka = mock(KafkaTemplate.class);
        registry = new SimpleMeterRegistry();
        when(kafka.send(any(ProducerRecord.class))).thenReturn(CompletableFuture.completedFuture(mock(SendResult.class)));
        when(repo.save(any(DeadLetterEvent.class))).thenAnswer(inv -> inv.getArgument(0));
        service = new DeadLetterAdminService(repo, kafka, mapper, new ReconMetrics(registry), "raw.topic");
    }

    private DeadLetterEvent dead(String status, String payload) {
        return DeadLetterEvent.builder().id(7L).tenantId("t1").transactionId("tx").status(status)
                .payload(payload).dlqTopic("raw.topic.DLQ").receivedAt(Instant.now()).build();
    }

    private String payload() throws Exception {
        return mapper.writeValueAsString(new TransactionEvent("tx", "t1", "o1",
                new MonetaryAmount(new BigDecimal("5.00"), "USD"), TransactionEventType.ORDER, Instant.now()));
    }

    @Test
    @SuppressWarnings("unchecked")
    void redrivePublishesWithFreshMessageIdAndClosesRow() throws Exception {
        when(repo.findByIdAndTenantId(7L, "t1")).thenReturn(Optional.of(dead("DEAD", payload())));

        DeadLetterEvent result = service.redrive("t1", 7L, "ops");

        ArgumentCaptor<ProducerRecord<String, Object>> sent = ArgumentCaptor.forClass(ProducerRecord.class);
        verify(kafka).send(sent.capture());
        assertThat(sent.getValue().topic()).isEqualTo("raw.topic");
        assertThat(sent.getValue().key()).isEqualTo("t1:o1");
        assertThat(((TransactionEvent) sent.getValue().value()).messageId()).isEqualTo("dlq:7");
        assertThat(result.getStatus()).isEqualTo("REDRIVEN");
        assertThat(result.getResolvedBy()).isEqualTo("ops");
    }

    @Test
    void otherTenantsRowIsNotFound() {
        when(repo.findByIdAndTenantId(7L, "t2")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.redrive("t2", 7L, "ops")).isInstanceOf(NotFoundException.class);
        verify(kafka, never()).send(any(ProducerRecord.class));
    }

    @Test
    void secondRedriveAndMissingPayloadAreRefused() {
        when(repo.findByIdAndTenantId(7L, "t1")).thenReturn(Optional.of(dead("REDRIVEN", "{}")));
        assertThatThrownBy(() -> service.redrive("t1", 7L, "ops")).isInstanceOf(ConflictException.class);

        when(repo.findByIdAndTenantId(8L, "t1")).thenReturn(Optional.of(dead("DEAD", null)));
        assertThatThrownBy(() -> service.redrive("t1", 8L, "ops")).isInstanceOf(ConflictException.class);
        verify(kafka, never()).send(any(ProducerRecord.class));
    }

    @Test
    void discardClosesRowWithoutPublishing() {
        when(repo.findByIdAndTenantId(7L, "t1")).thenReturn(Optional.of(dead("DEAD", null)));
        assertThat(service.discard("t1", 7L, "ops").getStatus()).isEqualTo("DISCARDED");
        verify(kafka, never()).send(any(ProducerRecord.class));
    }

    @Test
    void depthGaugeFollowsDeadCount() {
        when(repo.countByStatus("DEAD")).thenReturn(12L);
        service.refreshDepth();
        assertThat(registry.get("reconguard.recon.dlq.depth").gauge().value()).isEqualTo(12.0);
    }
}
