package io.reconguard.ai.repository;

import io.reconguard.ai.domain.KnownIssue;
import io.reconguard.ai.dto.VectorMatchProjection;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface KnownIssueRepository extends JpaRepository<KnownIssue, String> {

    @Query(value = """
            SELECT 
                k.issue_id AS issueId,
                k.pattern_name AS patternName,
                k.category AS category,
                k.description AS description,
                k.recommended_action AS recommendedAction,
                (1 - (k.embedding <=> CAST(:vector AS vector))) AS similarity,
                k.confidence_threshold AS confidenceThreshold
            FROM known_issues k
            WHERE k.embedding IS NOT NULL
              AND (k.tenant_id IS NULL OR k.tenant_id = :tenantId)
              AND (k.gateway IS NULL OR LOWER(k.gateway) = LOWER(CAST(:gateway AS VARCHAR)))
              AND (k.error_code IS NULL OR LOWER(k.error_code) = LOWER(CAST(:errorCode AS VARCHAR)))
            ORDER BY k.embedding <=> CAST(:vector AS vector) ASC
            LIMIT :topK
            """, nativeQuery = true)
    List<VectorMatchProjection> findTopKSimilarIssues(
            @Param("vector") String vectorString,
            @Param("topK") int topK,
            @Param("tenantId") String tenantId,
            @Param("gateway") String gateway,
            @Param("errorCode") String errorCode
    );
}