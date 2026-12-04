package io.reconguard.ai.service;

import io.reconguard.ai.domain.ResolutionSuggestion;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * G4.4: writes auto-resolve decisions to the append-only {@code audit_log} (V27, owned by the engine). Failure to write
 * is logged, never thrown: the audit is best-effort here and must not block classification.
 */
@Slf4j
@Component
public class AutoResolveAuditor {

    public static final String ACTOR = "ai-worker";
    public static final String APPLIED = "AUTO_RESOLVE_APPLIED";
    public static final String DRY_RUN = "AUTO_RESOLVE_DRY_RUN";

    private final JdbcTemplate jdbc;

    public AutoResolveAuditor(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void record(ResolutionSuggestion s) {
        String action = s.isAutoApplied() ? APPLIED : DRY_RUN;
        String details = "tx=" + s.getTransactionId() + " issue=" + s.getMatchedIssueId() + " score=" + s.getConfidenceScore()
                + " action=" + s.getSuggestedAction();
        try {
            jdbc.update("INSERT INTO audit_log (tenant_id, actor, action, resource_type, resource_id, details) "
                            + "VALUES (?, ?, ?, 'resolution_suggestion', ?, ?)",
                    s.getTenantId(), ACTOR, action, s.getSuggestionId(),
                    details.length() > 4000 ? details.substring(0, 4000) : details);
        } catch (Exception e) {
            log.warn("Could not write auto-resolve audit entry for {}", s.getSuggestionId(), e);
        }
    }
}
