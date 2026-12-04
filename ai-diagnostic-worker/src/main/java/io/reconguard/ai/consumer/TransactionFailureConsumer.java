package io.reconguard.ai.consumer;

import io.reconguard.ai.builder.FailureContextBuilder;
import io.reconguard.ai.domain.ResolutionSuggestion;
import io.reconguard.ai.dto.VectorMatchProjection;
import io.reconguard.ai.metrics.AiDiagnosticMetrics;
import io.reconguard.ai.repository.FailureRecordRepository;
import io.reconguard.ai.repository.ReclassificationQueueRepository;
import io.reconguard.ai.repository.ResolutionSuggestionRepository;
import io.reconguard.ai.resilience.EmbeddingUnavailableException;
import io.reconguard.ai.resilience.ResilientEmbedder;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.reconguard.ai.service.EmbeddingService;
import io.reconguard.ai.service.ResolutionSuggestionBuilder;
import io.reconguard.ai.service.RuleBasedClassifier;
import io.reconguard.ai.service.VectorSimilaritySearchService;
import io.reconguard.common.event.TransactionFailureEvent;
import io.reconguard.common.logging.TransactionMdc;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Slf4j
@Component
public class TransactionFailureConsumer {

    private final FailureContextBuilder failureContextBuilder;
    private final EmbeddingService embeddingService;
    private final VectorSimilaritySearchService vectorSearchService;
    private final ResolutionSuggestionBuilder suggestionBuilder;
    private final ResolutionSuggestionRepository suggestionRepository;
    private final AiDiagnosticMetrics metrics;
    private final FailureRecordRepository failureRecords;
    private final ResilientEmbedder embedder;
    private final ReclassificationQueueRepository reclassificationQueue;
    private final ObjectMapper objectMapper;

    private static final int TOP_K_MATCHES = 3;

    /** G4.1 stage 1; absent in unit tests that construct the consumer directly. */
    private RuleBasedClassifier ruleClassifier;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setRuleClassifier(RuleBasedClassifier ruleClassifier) {
        this.ruleClassifier = ruleClassifier;
    }

    /** G4.4 audit trail for auto-resolve decisions; absent in unit tests. */
    private io.reconguard.ai.service.AutoResolveAuditor auditor;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setAuditor(io.reconguard.ai.service.AutoResolveAuditor auditor) {
        this.auditor = auditor;
    }

    /** G4.8 optional RAG explainer (feature flag, default off); absent => no explanation. */
    private io.reconguard.ai.rag.RagExplanationService ragService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setRagService(io.reconguard.ai.rag.RagExplanationService ragService) {
        this.ragService = ragService;
    }

    /** Without resilience wiring: direct embedding call, no parking queue (unit tests). */
    public TransactionFailureConsumer(
            FailureContextBuilder failureContextBuilder,
            EmbeddingService embeddingService,
            VectorSimilaritySearchService vectorSearchService,
            ResolutionSuggestionBuilder suggestionBuilder,
            ResolutionSuggestionRepository suggestionRepository,
            AiDiagnosticMetrics metrics,
            FailureRecordRepository failureRecords) {
        this(failureContextBuilder, embeddingService, vectorSearchService, suggestionBuilder, suggestionRepository,
                metrics, failureRecords, ResilientEmbedder.passthrough(embeddingService), null, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public TransactionFailureConsumer(
            FailureContextBuilder failureContextBuilder,
            EmbeddingService embeddingService,
            VectorSimilaritySearchService vectorSearchService,
            ResolutionSuggestionBuilder suggestionBuilder,
            ResolutionSuggestionRepository suggestionRepository,
            AiDiagnosticMetrics metrics,
            FailureRecordRepository failureRecords,
            ResilientEmbedder embedder,
            ReclassificationQueueRepository reclassificationQueue,
            ObjectMapper objectMapper) {
        this.embedder = embedder;
        this.reclassificationQueue = reclassificationQueue;
        this.objectMapper = objectMapper;
        this.failureRecords = failureRecords;
        this.failureContextBuilder = failureContextBuilder;
        this.embeddingService = embeddingService;
        this.vectorSearchService = vectorSearchService;
        this.suggestionBuilder = suggestionBuilder;
        this.suggestionRepository = suggestionRepository;
        this.metrics = metrics;
    }

    /**
     * Listens to failed transaction events from Kafka, builds context prompts,
     * generates vector embeddings, queries known_issues via pgvector, and persists
     * the AI diagnostic resolution suggestion.
     */
    @Transactional
    @KafkaListener(
            topics = "${reconguard.topics.failed-transactions:reconguard.transactions.failures}",
            groupId = "${reconguard.ai.failure-consumer.group-id:ai-diagnostic-worker-group}",
            containerFactory = "failureKafkaListenerContainerFactory"
    )
    public void consumeFailureEvent(TransactionFailureEvent event,
                                    @Header(name = TransactionMdc.CORRELATION_HEADER, required = false) String correlationHeader,
                                    @Header(name = TransactionMdc.TRACEPARENT_HEADER, required = false) String traceparentHeader) {
        try (TransactionMdc ignored = TransactionMdc.open(
                event.tenantId(), event.orderId(), event.transactionId(), correlationHeader, traceparentHeader)) {
            processFailure(event);
        }
    }

    /**
     * G3.3: re-run classification for a parked failure. Returns true when it was classified normally (the queue row
     * can be dropped), false when embeddings are still unavailable (the row was re-parked).
     */
    @Transactional
    public boolean reclassify(TransactionFailureEvent event) {
        try (TransactionMdc ignored = TransactionMdc.open(
                event.tenantId(), event.orderId(), event.transactionId(), (String) null, (String) null)) {
            return processFailure(event);
        }
    }

    /** Header-less entry point (direct calls, tests). */
    public void consumeFailureEvent(TransactionFailureEvent event) {
        consumeFailureEvent(event, null, null);
    }

    /** KnownIssue category of the matched issue (low cardinality metric tag), or "NONE" when unmatched. */
    static String matchedCategory(ResolutionSuggestion suggestion, List<VectorMatchProjection> topMatches) {
        if (suggestion.getMatchedIssueId() == null || topMatches == null || topMatches.isEmpty()) {
            return "NONE";
        }
        VectorMatchProjection top = topMatches.get(0);
        String category = top.getCategory();
        return category != null && !category.isBlank() ? category : "NONE";
    }

    /** @return true when classified normally, false when parked because embeddings are unavailable */
    private boolean processFailure(TransactionFailureEvent event) {
        log.info("Received failure event for processing: TxID={}, Tenant={}",
                event.transactionId(), event.tenantId());

        try {
            // 0. G4.1 stage 1: deterministic rules run before (and without) any embedding call.
            java.util.Optional<RuleBasedClassifier.RuleResult> rule =
                    ruleClassifier == null ? java.util.Optional.empty() : ruleClassifier.classify(event);
            if (rule.isPresent()) {
                ResolutionSuggestion ruled = suggestionBuilder.buildFromRule(event, rule.get());
                failureRecords.findFailureId(event.tenantId(), event.transactionId()).ifPresent(ruled::setFailureId);
                suggestionRepository.save(ruled);
                metrics.incrementFailuresProcessed(event.tenantId(), "success");
                metrics.incrementSuggestionOutcome(event.tenantId(), ruled.getStatus(), rule.get().category());
                metrics.incrementClassifier(event.tenantId(), "RULE");
                log.info("Rule {} classified TxID={} (no embedding computed)", rule.get().rule(), event.transactionId());
                return true;
            }

            // 1. Build structured failure context prompt
            String failureContext = failureContextBuilder.buildFailureContext(event);
            log.debug("Built failure context prompt:\n{}", failureContext);

            // 2. Generate vector embedding with timing metric
            long embedStart = System.nanoTime();
            float[] embedding;
            try {
                embedding = embedder.embed(failureContext);
            } catch (EmbeddingUnavailableException unavailable) {
                parkForReclassification(event, unavailable);
                return false;
            }
            metrics.recordEmbeddingLatency(System.nanoTime() - embedStart, embedder.modelName());

            // Store the context embedding on the engine-written failure row; keep its id for linking
            Optional<UUID> failureId = failureRecords.attachEmbedding(
                    event.tenantId(), event.transactionId(), embedding);

            // 3. Perform pgvector HNSW similarity search
            boolean hasPins = (event.gateway() != null && !event.gateway().isBlank())
                    || (event.errorCode() != null && !event.errorCode().isBlank());
            List<VectorMatchProjection> topMatches = hasPins
                    ? vectorSearchService.searchSimilarIssues(embedding, TOP_K_MATCHES, event.tenantId(),
                            event.gateway(), event.errorCode())
                    : vectorSearchService.searchSimilarIssues(embedding, TOP_K_MATCHES, event.tenantId());

            // 4. Apply multi-tier threshold classification
            ResolutionSuggestion suggestion = suggestionBuilder.buildSuggestion(event, topMatches);

            failureId.ifPresent(suggestion::setFailureId);

            // G4.8: advisory explanation only; computed after classification and never read back by it.
            if (ragService != null) {
                ragService.explainAsJson(failureContext, topMatches).ifPresent(suggestion::setAiExplanation);
            }

            // 5. Persist diagnosis to PostgreSQL (deterministic id => redelivery upserts, A2.9)
            suggestionRepository.save(suggestion);

            // AUTO_RESOLVED: flag the failure resolved. No transaction status change or money movement (G4.4).
            if (suggestion.isAutoApplied()) {
                failureRecords.markResolved(event.tenantId(), event.transactionId());
            }
            if (auditor != null && "AUTO_RESOLVED".equals(suggestion.getStatus())) {
                auditor.record(suggestion); // AUTO_RESOLVE_APPLIED or AUTO_RESOLVE_DRY_RUN (G4.4)
            }

            // 6. Record success and outcome metrics
            metrics.incrementFailuresProcessed(event.tenantId(), "success");
            metrics.incrementSuggestionOutcome(
                    event.tenantId(),
                    suggestion.getStatus(),
                    matchedCategory(suggestion, topMatches));
            metrics.incrementClassifier(event.tenantId(), suggestion.getClassifier());

            log.info("Successfully persisted AI diagnosis suggestion ID={} for TxID={} with Status={}",
                    suggestion.getSuggestionId(), event.transactionId(), suggestion.getStatus());
            return true;

        } catch (Exception ex) {
            metrics.incrementFailuresProcessed(event.tenantId(), "error");
            log.error("Failed to process AI diagnosis for transaction ID: {}", event.transactionId(), ex);
            // Allow Kafka retry / DLQ container factory configuration to handle transient errors
            throw ex;
        }
    }

    private void parkForReclassification(TransactionFailureEvent event, EmbeddingUnavailableException cause) {
        log.warn("Embedding unavailable for TxID={} ({}); saving NEEDS_REVIEW and queueing re-classification",
                event.transactionId(), cause.getMessage());
        Optional<UUID> failureId = failureRecords.attachEmbedding(event.tenantId(), event.transactionId(), null);
        ResolutionSuggestion suggestion = suggestionBuilder.buildEmbeddingUnavailable(event);
        failureId.ifPresent(suggestion::setFailureId);
        suggestionRepository.save(suggestion);
        if (reclassificationQueue != null && objectMapper != null) {
            try {
                reclassificationQueue.enqueue(event.tenantId(), event.transactionId(),
                        objectMapper.writeValueAsString(event), EmbeddingUnavailableException.REASON);
            } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
                throw new IllegalStateException("Cannot serialise failure event for re-classification", e);
            }
        }
        metrics.incrementEmbeddingUnavailable(event.tenantId(),
                cause.getCause() != null ? cause.getCause().getClass().getSimpleName() : "unknown");
        metrics.incrementFailuresProcessed(event.tenantId(), "degraded");
        metrics.incrementSuggestionOutcome(event.tenantId(), suggestion.getStatus(), "NONE");
    }
}
