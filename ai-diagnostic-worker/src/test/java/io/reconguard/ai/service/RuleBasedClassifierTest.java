package io.reconguard.ai.service;

import io.reconguard.ai.consumer.TransactionFailureConsumer;
import io.reconguard.ai.domain.ResolutionSuggestion;
import io.reconguard.ai.builder.FailureContextBuilder;
import io.reconguard.ai.metrics.AiDiagnosticMetrics;
import io.reconguard.ai.repository.FailureRecordRepository;
import io.reconguard.ai.repository.ResolutionSuggestionRepository;
import io.reconguard.common.event.TransactionFailureEvent;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RuleBasedClassifierTest {

    private final RuleBasedClassifier classifier = new RuleBasedClassifier("sepa, ach");

    private static TransactionFailureEvent event(String amount, String currency, String reason, String gateway, String code) {
        return new TransactionFailureEvent("tx", "t1", "o1", new BigDecimal(amount), currency, "FAILED",
                reason, Instant.now(), gateway, code, null);
    }

    @Test
    void duplicateByText() {
        assertThat(classifier.classify(event("10", "USD", "Duplicate event received", null, null)))
                .get().extracting(RuleBasedClassifier.RuleResult::rule).isEqualTo("DUPLICATE");
        assertThat(classifier.classify(event("10", "USD", "x", "stripe", "idempotency_key_reuse")))
                .get().extracting(RuleBasedClassifier.RuleResult::rule).isEqualTo("DUPLICATE");
    }

    @Test
    void zeroDecimalCurrencyWithFractionalAmount() {
        assertThat(classifier.classify(event("100.50", "JPY", "Unmatched window expiration", null, null)))
                .get().extracting(RuleBasedClassifier.RuleResult::rule).isEqualTo("ZERO_DECIMAL_MISMATCH");
        // whole JPY amount, or fractional USD, is not a mismatch
        assertThat(classifier.classify(event("100.0000", "JPY", "Unmatched window expiration", null, null))).isEmpty();
        assertThat(classifier.classify(event("100.50", "USD", "Unmatched window expiration", null, null))).isEmpty();
    }

    @Test
    void refundBeforeSettlementAndFxDrift() {
        assertThat(classifier.classify(event("10", "USD", "refund posted before settlement", null, null)))
                .get().extracting(RuleBasedClassifier.RuleResult::rule).isEqualTo("REFUND_BEFORE_SETTLEMENT");
        assertThat(classifier.classify(event("10", "EUR", "currency mismatch between legs", null, null)))
                .get().extracting(RuleBasedClassifier.RuleResult::rule).isEqualTo("FX_DRIFT");
    }

    @Test
    void settlementLagNeedsAsyncGatewayAndMissingLeg() {
        assertThat(classifier.classify(event("10", "EUR", "Unmatched window expiration", "SEPA", null)))
                .get().extracting(RuleBasedClassifier.RuleResult::rule).isEqualTo("SETTLEMENT_LAG");
        assertThat(classifier.classify(event("10", "EUR", "Unmatched window expiration", "stripe", null))).isEmpty();
        assertThat(classifier.classify(event("10", "EUR", "Unmatched window expiration", null, null))).isEmpty();
    }

    @Test
    void ruleSuggestionIsNeverAutoResolvedAndTaggedRule() {
        ResolutionSuggestionBuilder builder = new ResolutionSuggestionBuilder();
        TransactionFailureEvent e = event("10", "EUR", "Unmatched window expiration", "sepa", null);
        ResolutionSuggestion s = builder.buildFromRule(e, classifier.classify(e).orElseThrow());
        assertThat(s.getClassifier()).isEqualTo("RULE");
        assertThat(s.getStatus()).isEqualTo("AUTO_CLASSIFIED");
        assertThat(s.isAutoApplied()).isFalse();
        assertThat(s.getMatchedIssueId()).isEqualTo("ISSUE-002");
        assertThat(builder.buildSuggestion(e, java.util.List.of()).getClassifier()).isEqualTo("VECTOR");
    }

    @Test
    void ruleHitSkipsEmbeddingAndVectorSearch() {
        EmbeddingService embedding = mock(EmbeddingService.class);
        VectorSimilaritySearchService search = mock(VectorSimilaritySearchService.class);
        ResolutionSuggestionRepository repo = mock(ResolutionSuggestionRepository.class);
        FailureRecordRepository failures = mock(FailureRecordRepository.class);
        AiDiagnosticMetrics metrics = mock(AiDiagnosticMetrics.class);
        when(failures.findFailureId(any(), any())).thenReturn(Optional.empty());
        TransactionFailureConsumer consumer = new TransactionFailureConsumer(new FailureContextBuilder(), embedding,
                search, new ResolutionSuggestionBuilder(), repo, metrics, failures);
        consumer.setRuleClassifier(classifier);

        consumer.consumeFailureEvent(event("10", "EUR", "Unmatched window expiration", "sepa", null));

        verify(embedding, never()).embed(any());
        verify(repo).save(any(ResolutionSuggestion.class));
        verify(metrics).incrementClassifier("t1", "RULE");
    }
}
