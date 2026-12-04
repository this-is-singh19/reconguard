package io.reconguard.ai.service;

import io.reconguard.ai.dto.VectorMatchProjection;
import io.reconguard.ai.domain.ResolutionSuggestion;
import io.reconguard.common.ai.AutoResolveGuardrails;
import io.reconguard.common.event.TransactionFailureEvent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Slf4j
@Component
public class ResolutionSuggestionBuilder {

    private static final double HIGH_CONFIDENCE_THRESHOLD = 0.90;
    private static final double MEDIUM_CONFIDENCE_THRESHOLD = 0.75;

    /** G2.3: optional per-tenant opt-in for AUTO_RESOLVED; absent (unit tests, engine classpath) means allowed. */
    private AutoResolvePolicy autoResolvePolicy;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setAutoResolvePolicy(AutoResolvePolicy autoResolvePolicy) {
        this.autoResolvePolicy = autoResolvePolicy;
    }

    /**
     * Maps the top vector match against threshold boundaries and constructs
     * a ResolutionSuggestion entity ready for persistence.
     */
    public ResolutionSuggestion buildSuggestion(TransactionFailureEvent event, List<VectorMatchProjection> matches) {
        // Deterministic id: redelivery of the same failure upserts the same row (A2.9).
        String suggestionId = suggestionId(event.tenantId(), event.transactionId());
        Instant now = Instant.now();

        if (matches == null || matches.isEmpty()) {
            log.info("No vector matches found for TxID: {}. Defaulting to NEEDS_REVIEW.", event.transactionId());
            return buildFallbackSuggestion(suggestionId, event, "No vector similarity match found in known_issues library.", now);
        }

        VectorMatchProjection topMatch = matches.get(0);
        double similarityScore = topMatch.getSimilarity() != null ? topMatch.getSimilarity() : 0.0;
        BigDecimal formattedScore = BigDecimal.valueOf(similarityScore).setScale(4, RoundingMode.HALF_UP);

        String status;
        String reasoning;
        String suggestedAction;
        boolean dryRun = false;

        // G1.9: one global set (0.90 / 0.75). A known issue may raise or lower its own AUTO_CLASSIFIED cutoff via
        // known_issues.confidence_threshold; the AUTO_RESOLVED bar is never lowered below 0.90.
        double override = topMatch.getConfidenceThreshold() != null ? topMatch.getConfidenceThreshold() : 0.0;
        double mediumThreshold = override > 0 && override <= 1 ? override : MEDIUM_CONFIDENCE_THRESHOLD;
        double highThreshold = Math.max(HIGH_CONFIDENCE_THRESHOLD, mediumThreshold);

        boolean autoResolveAllowed = autoResolvePolicy == null || autoResolvePolicy.isAutoResolveAllowed(event.tenantId());
        if (similarityScore >= highThreshold && !autoResolveAllowed) {
            // G2.3: tenant has not opted in to auto-resolution; keep the match but require a human to confirm.
            status = "AUTO_CLASSIFIED";
            reasoning = String.format("High confidence vector match (Score: %.4f) against pattern '%s' [%s]; auto-resolve is not enabled for this tenant. Manual confirmation advised.",
                    similarityScore, topMatch.getPatternName(), topMatch.getIssueId());
            suggestedAction = "REVIEW_RECOMMENDED: " + topMatch.getRecommendedAction();

        } else if (similarityScore >= highThreshold && !AutoResolveGuardrails.isSafe(topMatch.getRecommendedAction())) {
            // G4.4: only allow-listed, reversible actions are auto-applied; anything else (money-moving) needs approval.
            status = "AUTO_CLASSIFIED";
            reasoning = String.format("High confidence vector match (Score: %.4f) against pattern '%s' [%s]; action is not on the auto-resolve allow-list, human approval required.",
                    similarityScore, topMatch.getPatternName(), topMatch.getIssueId());
            suggestedAction = "APPROVAL_REQUIRED: " + topMatch.getRecommendedAction();

        } else if (similarityScore >= highThreshold) {
            status = "AUTO_RESOLVED";
            dryRun = autoResolvePolicy != null && autoResolvePolicy.isDryRun(event.tenantId());
            reasoning = String.format("%sHigh confidence vector match (Score: %.4f) against pattern '%s' [%s]. %s",
                    dryRun ? "[DRY-RUN: not applied] " : "", similarityScore, topMatch.getPatternName(),
                    topMatch.getIssueId(), topMatch.getDescription());
            suggestedAction = topMatch.getRecommendedAction();

        } else if (similarityScore >= mediumThreshold) {
            status = "AUTO_CLASSIFIED";
            reasoning = String.format("Moderate confidence vector match (Score: %.4f) against pattern '%s' [%s]. Manual confirmation advised.",
                    similarityScore, topMatch.getPatternName(), topMatch.getIssueId());
            suggestedAction = "REVIEW_RECOMMENDED: " + topMatch.getRecommendedAction();

        } else {
            status = "NEEDS_REVIEW";
            reasoning = String.format("Low confidence match (Score: %.4f) below minimum %.2f threshold. Highest similarity was '%s'.",
                    similarityScore, mediumThreshold, topMatch.getPatternName());
            suggestedAction = "ESCALATE_TO_OPERATOR: Inspect missing pair event or gateway timeout parameters.";
        }

        ResolutionSuggestion suggestion = new ResolutionSuggestion();
        suggestion.setSuggestionId(suggestionId);
        suggestion.setTransactionId(event.transactionId());
        suggestion.setTenantId(event.tenantId());
        suggestion.setMatchedIssueId(topMatch.getIssueId());
        suggestion.setConfidenceScore(formattedScore);
        suggestion.setStatus(status);
        suggestion.setAutoApplied("AUTO_RESOLVED".equals(status) && !dryRun);
        suggestion.setClassifier("VECTOR");
        suggestion.setReasoning(reasoning);
        suggestion.setSuggestedAction(suggestedAction);
        suggestion.setCreatedAt(now);

        log.info("Built resolution suggestion for TxID: {}, Status: {}, Score: {}",
                event.transactionId(), status, formattedScore);

        return suggestion;
    }

    /**
     * G4.1: result of a deterministic rule. Never AUTO_RESOLVED: a rule hit is a classification that a human confirms
     * (G4.4 keeps auto-apply behind its own guardrails).
     */
    public ResolutionSuggestion buildFromRule(TransactionFailureEvent event, RuleBasedClassifier.RuleResult rule) {
        ResolutionSuggestion s = new ResolutionSuggestion();
        s.setSuggestionId(suggestionId(event.tenantId(), event.transactionId()));
        s.setTransactionId(event.transactionId());
        s.setTenantId(event.tenantId());
        s.setMatchedIssueId(rule.issueId());
        s.setConfidenceScore(new BigDecimal("0.9500"));
        s.setStatus("AUTO_CLASSIFIED");
        s.setAutoApplied(false);
        s.setClassifier("RULE");
        s.setReasoning(rule.reasoning());
        s.setSuggestedAction("REVIEW_RECOMMENDED: " + rule.action());
        s.setCreatedAt(Instant.now());
        return s;
    }

    /** G3.3: embedding provider unavailable; a human-visible NEEDS_REVIEW row that the re-classification job will replace. */
    public ResolutionSuggestion buildEmbeddingUnavailable(TransactionFailureEvent event) {
        ResolutionSuggestion s = buildFallbackSuggestion(suggestionId(event.tenantId(), event.transactionId()), event,
                "reason=EMBEDDING_UNAVAILABLE: embedding provider unavailable; queued for automatic re-classification.",
                Instant.now());
        s.setSuggestedAction("AWAIT_RECLASSIFICATION: will be re-classified automatically when embeddings recover.");
        return s;
    }

    public static String suggestionId(String tenantId, String transactionId) {
        return "sug-" + UUID.nameUUIDFromBytes((tenantId + ":" + transactionId).getBytes(StandardCharsets.UTF_8));
    }

    private ResolutionSuggestion buildFallbackSuggestion(String id, TransactionFailureEvent event, String reason, Instant now) {
        ResolutionSuggestion suggestion = new ResolutionSuggestion();
        suggestion.setSuggestionId(id);
        suggestion.setTransactionId(event.transactionId());
        suggestion.setTenantId(event.tenantId());
        suggestion.setMatchedIssueId(null);
        suggestion.setConfidenceScore(BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP));
        suggestion.setStatus("NEEDS_REVIEW");
        suggestion.setReasoning(reason);
        suggestion.setSuggestedAction("MANUAL_INVESTIGATION_REQUIRED: No corresponding failure pattern matched in knowledge base.");
        suggestion.setCreatedAt(now);
        return suggestion;
    }
}