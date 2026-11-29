package io.reconguard.ai.service;

import io.reconguard.ai.dto.VectorMatchProjection;
import io.reconguard.ai.metrics.AiDiagnosticMetrics;
import io.reconguard.ai.repository.KnownIssueRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Arrays;
import java.util.List;

@Slf4j
@Service
public class VectorSimilaritySearchService {

    private final KnownIssueRepository knownIssueRepository;
    private final AiDiagnosticMetrics metrics;

    public VectorSimilaritySearchService(KnownIssueRepository knownIssueRepository, AiDiagnosticMetrics metrics) {
        this.knownIssueRepository = knownIssueRepository;
        this.metrics = metrics;
    }

    /**
     * Executes top-K cosine similarity search against known_issues using pgvector HNSW index.
     *
     * @param embedding Float array vector returned by EmbeddingService
     * @param topK Number of nearest neighbors to retrieve
     * @param tenantId failing transaction's tenant: its own issues plus global (tenant_id IS NULL) issues are searched
     * @return List of matching projections sorted descending by similarity score
     */
    @Transactional(readOnly = true)
    public List<VectorMatchProjection> searchSimilarIssues(float[] embedding, int topK, String tenantId) {
        return searchSimilarIssues(embedding, topK, tenantId, null, null);
    }

    /** G4.1 hybrid search: issues pinned to another gateway / error code are filtered out in SQL before ranking. */
    @Transactional(readOnly = true)
    public List<VectorMatchProjection> searchSimilarIssues(float[] embedding, int topK, String tenantId,
                                                           String gateway, String errorCode) {
        if (embedding == null || embedding.length == 0) {
            log.warn("Empty or null embedding passed to similarity search");
            return List.of();
        }

        long startTime = System.nanoTime();
        try {
            // Convert float array to PostgreSQL vector literal string: '[0.1, 0.2, ...]'
            String vectorString = Arrays.toString(embedding);

            log.debug("Executing pgvector top-{} similarity search", topK);
            List<VectorMatchProjection> matches = knownIssueRepository.findTopKSimilarIssues(vectorString, topK, tenantId,
                    blankToNull(gateway), blankToNull(errorCode));

            log.info("Found {} vector matches in known_issues table", matches.size());
            matches.forEach(m -> log.debug("Match: IssueID={}, Category={}, Score={}",
                    m.getIssueId(), m.getCategory(), m.getSimilarity()));

            return matches;
        } finally {
            metrics.recordVectorSearchLatency(System.nanoTime() - startTime, tenantId);
        }
    }

    private static String blankToNull(String v) {
        return v == null || v.isBlank() ? null : v.trim();
    }
}
