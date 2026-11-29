package io.reconguard.reconciliation.replay;

import io.reconguard.common.model.TransactionEvent;
import io.reconguard.reconciliation.domain.PendingLeg;
import io.reconguard.reconciliation.domain.TransactionRecord;
import io.reconguard.reconciliation.repository.PendingLegRepository;
import io.reconguard.reconciliation.repository.ReconciliationFailureRepository;
import io.reconguard.reconciliation.repository.TransactionRepository;
import io.reconguard.reconciliation.service.LegSlaResolver;
import io.reconguard.reconciliation.tenant.config.TenantConfig;
import io.reconguard.reconciliation.tenant.config.TenantConfigService;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Pageable;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.transaction.PlatformTransactionManager;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** G2.5: which legs are selected, reopened and published, and with which ids. */
class ReplayServiceTest {

    private static final Instant FROM = Instant.parse("2026-03-01T00:00:00Z");
    private static final Instant TO = Instant.parse("2026-03-02T00:00:00Z");

    private TransactionRepository transactions;
    private PendingLegRepository pending;
    private ReconciliationFailureRepository failures;
    private KafkaTemplate<String, Object> kafka;
    private ReplayService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        transactions = mock(TransactionRepository.class);
        pending = mock(PendingLegRepository.class);
        failures = mock(ReconciliationFailureRepository.class);
        LegSlaResolver sla = mock(LegSlaResolver.class);
        when(sla.slaFor(any(), any(), any())).thenReturn(Duration.ofMinutes(5));
        TenantConfigService cfgs = mock(TenantConfigService.class);
        when(cfgs.get(any())).thenReturn(TenantConfig.empty().resolved(new BigDecimal("0.02"), Duration.ofSeconds(120)));
        kafka = mock(KafkaTemplate.class);
        when(kafka.send(any(ProducerRecord.class))).thenReturn(CompletableFuture.<SendResult<String, Object>>completedFuture(null));
        service = new ReplayService(transactions, pending, failures, sla, cfgs, kafka,
                mock(PlatformTransactionManager.class), "reconguard.transactions.raw");
    }

    private static TransactionRecord leg(String id, String status) {
        return TransactionRecord.builder().id(id).tenantId("t1").orderId("o1").correlationKey("o1")
                .amount(new BigDecimal("10.00")).currency("USD").type("ORDER").status(status).gateway("stripe")
                .eventTimestamp(FROM.plusSeconds(60)).build();
    }

    @Test
    void reopensFailedLegsAndPublishesAllWithReplayMessageIds() {
        when(transactions.findForReplay(eq("t1"), eq(FROM), eq(TO), anyCollection(), any(Pageable.class)))
                .thenReturn(List.of(leg("a", "FAILED"), leg("b", "UNRESOLVED")));
        when(transactions.reopenFailed(eq("a"), eq("t1"), any(), any())).thenReturn(1);

        var result = service.replay("t1", FROM, TO, false, "r-1");

        assertThat(result.replayId()).isEqualTo("r-1");
        assertThat(result.selected()).isEqualTo(2);
        assertThat(result.reopened()).isEqualTo(1);
        assertThat(result.published()).isEqualTo(2);
        verify(pending).save(any(PendingLeg.class));
        verify(failures).markResolved("t1", "a");
        verify(failures).obsoleteSuggestion("t1", "a");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<ProducerRecord<String, Object>> sent = ArgumentCaptor.forClass(ProducerRecord.class);
        verify(kafka, times(2)).send(sent.capture());
        ProducerRecord<String, Object> first = sent.getAllValues().get(0);
        assertThat(first.topic()).isEqualTo("reconguard.transactions.raw");
        assertThat(first.key()).isEqualTo("t1:o1");
        TransactionEvent event = (TransactionEvent) first.value();
        assertThat(event.messageId()).isEqualTo("replay:r-1:a");
        assertThat(event.transactionId()).isEqualTo("a");
        assertThat(event.effectiveCorrelationKey()).isEqualTo("o1");
    }

    @Test
    void defaultSelectionExcludesMatchedLegs() {
        service.replay("t1", FROM, TO, false, null);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<java.util.Collection<String>> statuses = ArgumentCaptor.forClass(java.util.Collection.class);
        verify(transactions).findForReplay(eq("t1"), eq(FROM), eq(TO), statuses.capture(), any());
        assertThat(statuses.getValue()).containsExactlyInAnyOrder("UNRESOLVED", "FAILED");

        service.replay("t1", FROM, TO, true, null);
        verify(transactions, times(2)).findForReplay(eq("t1"), eq(FROM), eq(TO), statuses.capture(), any());
        assertThat(statuses.getValue()).contains("MATCHED");
    }

    @Test
    void legThatChangedStateDuringReopenIsNotPublished() {
        when(transactions.findForReplay(any(), any(), any(), anyCollection(), any())).thenReturn(List.of(leg("a", "FAILED")));
        when(transactions.reopenFailed(eq("a"), any(), any(), any())).thenReturn(0);
        var result = service.replay("t1", FROM, TO, false, "r");
        assertThat(result.published()).isZero();
        verify(kafka, never()).send(any(ProducerRecord.class));
        verify(pending, never()).save(any());
    }

    @Test
    void rejectsBadRangeAndOversizedSelection() {
        assertThatThrownBy(() -> service.replay("t1", TO, FROM, false, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.replay("t1", null, TO, false, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.replay("t1", FROM, TO, false, "x".repeat(65))).isInstanceOf(IllegalArgumentException.class);

        List<TransactionRecord> many = java.util.Collections.nCopies(ReplayService.MAX_LEGS_PER_REPLAY + 1, leg("a", "UNRESOLVED"));
        when(transactions.findForReplay(any(), any(), any(), anyCollection(), any())).thenReturn(many);
        assertThatThrownBy(() -> service.replay("t1", FROM, TO, false, null)).hasMessageContaining("narrow");
        verify(kafka, never()).send(any(ProducerRecord.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void kafkaFailureSurfacesWithResumeHint() {
        when(transactions.findForReplay(any(), any(), any(), anyCollection(), any())).thenReturn(List.of(leg("a", "UNRESOLVED")));
        when(kafka.send(any(ProducerRecord.class))).thenReturn(CompletableFuture.failedFuture(new RuntimeException("broker down")));
        assertThatThrownBy(() -> service.replay("t1", FROM, TO, false, "r-9"))
                .hasMessageContaining("same replayId");
    }
}
