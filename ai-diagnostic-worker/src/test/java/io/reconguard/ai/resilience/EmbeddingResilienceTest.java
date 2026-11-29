package io.reconguard.ai.resilience;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.reconguard.ai.builder.FailureContextBuilder;
import io.reconguard.ai.consumer.TransactionFailureConsumer;
import io.reconguard.ai.domain.ResolutionSuggestion;
import io.reconguard.ai.metrics.AiDiagnosticMetrics;
import io.reconguard.ai.repository.FailureRecordRepository;
import io.reconguard.ai.repository.ReclassificationQueueRepository;
import io.reconguard.ai.repository.ResolutionSuggestionRepository;
import io.reconguard.ai.service.EmbeddingService;
import io.reconguard.ai.service.ResolutionSuggestionBuilder;
import io.reconguard.ai.service.VectorSimilaritySearchService;
import io.reconguard.common.event.TransactionFailureEvent;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/** G3.3: circuit breaker, timeout and bulkhead around embeddings; degraded path parks the failure. */
class EmbeddingResilienceTest {

    private final EmbeddingService delegate = mock(EmbeddingService.class);

    private ResilientEmbedder embedder(Duration timeout, int minCalls, int maxConcurrent) {
        return new ResilientEmbedder(delegate, new SimpleMeterRegistry(), timeout, 50f, minCalls,
                Duration.ofSeconds(60), maxConcurrent);
    }

    @Test
    void circuitOpensAfterRepeatedFailuresAndStopsCallingProvider() {
        when(delegate.embed(anyString())).thenThrow(new IllegalStateException("ollama down"));
        ResilientEmbedder e = embedder(Duration.ofSeconds(2), 3, 8);

        for (int i = 0; i < 3; i++) {
            assertThatThrownBy(() -> e.embed("x")).isInstanceOf(EmbeddingUnavailableException.class);
        }
        assertThat(e.isOpen()).isTrue();
        clearInvocations(delegate);

        assertThatThrownBy(() -> e.embed("x")).isInstanceOf(EmbeddingUnavailableException.class);
        verifyNoInteractions(delegate);
    }

    @Test
    void slowProviderTimesOut() {
        when(delegate.embed(anyString())).thenAnswer(inv -> {
            Thread.sleep(2000);
            return new float[]{1f};
        });
        ResilientEmbedder e = embedder(Duration.ofMillis(100), 10, 8);

        assertThatThrownBy(() -> e.embed("x")).isInstanceOf(EmbeddingUnavailableException.class);
    }

    @Test
    void healthyProviderReturnsEmbedding() {
        when(delegate.embed("x")).thenReturn(new float[]{0.5f});
        assertThat(embedder(Duration.ofSeconds(2), 5, 8).embed("x")).containsExactly(0.5f);
    }

    @Test
    void consumerSavesNeedsReviewAndQueuesWhenEmbeddingUnavailable() throws Exception {
        ResilientEmbedder broken = mock(ResilientEmbedder.class);
        when(broken.embed(anyString())).thenThrow(new EmbeddingUnavailableException("down", new RuntimeException()));
        ResolutionSuggestionRepository repo = mock(ResolutionSuggestionRepository.class);
        ReclassificationQueueRepository queue = mock(ReclassificationQueueRepository.class);
        FailureRecordRepository failures = mock(FailureRecordRepository.class);
        when(failures.attachEmbedding(anyString(), anyString(), any())).thenReturn(Optional.empty());
        VectorSimilaritySearchService search = mock(VectorSimilaritySearchService.class);

        TransactionFailureConsumer consumer = new TransactionFailureConsumer(
                new FailureContextBuilder(), mock(EmbeddingService.class), search,
                new ResolutionSuggestionBuilder(), repo, mock(AiDiagnosticMetrics.class), failures,
                broken, queue, new ObjectMapper().registerModule(new JavaTimeModule()));

        boolean classified = consumer.reclassify(new TransactionFailureEvent(
                "tx-1", "t1", "o1", new BigDecimal("5.00"), "USD", "FAILED", "missing pair", Instant.now()));

        assertThat(classified).isFalse();
        ArgumentCaptor<ResolutionSuggestion> saved = ArgumentCaptor.forClass(ResolutionSuggestion.class);
        verify(repo).save(saved.capture());
        assertThat(saved.getValue().getStatus()).isEqualTo("NEEDS_REVIEW");
        assertThat(saved.getValue().getReasoning()).contains("reason=EMBEDDING_UNAVAILABLE");
        verify(queue).enqueue(eq("t1"), eq("tx-1"), contains("\"transactionId\":\"tx-1\""),
                eq("EMBEDDING_UNAVAILABLE"));
        verifyNoInteractions(search);
    }
}
