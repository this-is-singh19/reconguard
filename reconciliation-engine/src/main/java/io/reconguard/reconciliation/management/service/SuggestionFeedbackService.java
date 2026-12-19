package io.reconguard.reconciliation.management.service;

import io.reconguard.common.ai.FeedbackSql;
import io.reconguard.reconciliation.management.service.ManagementExceptions.NotFoundException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Set;

/**
 * G4.3: operator feedback on AI suggestions. The tenant always comes from the caller's token; a suggestion of
 * another tenant is reported as not found.
 */
@Service
public class SuggestionFeedbackService {

    public static final Set<String> VERDICTS = Set.of("ACCEPTED", "REJECTED", "CORRECTED");

    public record TierStats(String tier, long feedbackCount, long accepted, double acceptanceRate) {
    }

    public record Stats(List<TierStats> tiers, Double autoResolvedPrecision) {
    }

    /** G5.10b: suggestion row for the dashboard list; verdict is the caller's current feedback, if any. */
    public record SuggestionRow(String suggestionId, String transactionId, String status, double confidenceScore,
                                String matchedIssueId, String reasoning, String suggestedAction, boolean autoApplied,
                                String verdict, Instant createdAt) {
    }

    public record Proposal(String tier, double currentThreshold, double proposedThreshold, double observedPrecision,
                           int sampleSize, Instant createdAt) {
    }

    private final JdbcTemplate jdbc;

    public SuggestionFeedbackService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void submit(String tenantId, String suggestionId, String verdict, String correctedIssueId,
                       String comment, String actor) {
        String v = verdict == null ? "" : verdict.trim().toUpperCase(java.util.Locale.ROOT);
        if (!VERDICTS.contains(v)) {
            throw new IllegalArgumentException("verdict must be one of " + VERDICTS);
        }
        boolean corrected = "CORRECTED".equals(v);
        if (corrected && (correctedIssueId == null || correctedIssueId.isBlank())) {
            throw new IllegalArgumentException("correctedIssueId is required when verdict is CORRECTED");
        }
        if (!corrected && correctedIssueId != null && !correctedIssueId.isBlank()) {
            throw new IllegalArgumentException("correctedIssueId is only allowed when verdict is CORRECTED");
        }
        Integer suggestion = jdbc.queryForObject(
                "SELECT COUNT(*) FROM resolution_suggestions WHERE suggestion_id = ? AND tenant_id = ?",
                Integer.class, suggestionId, tenantId);
        if (suggestion == null || suggestion == 0) {
            throw new NotFoundException("Suggestion " + suggestionId + " not found");
        }
        if (corrected) {
            Integer issue = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM known_issues WHERE issue_id = ? AND (tenant_id IS NULL OR tenant_id = ?)",
                    Integer.class, correctedIssueId, tenantId);
            if (issue == null || issue == 0) {
                throw new IllegalArgumentException("Unknown correctedIssueId " + correctedIssueId);
            }
        }
        jdbc.update("""
                INSERT INTO suggestion_feedback (tenant_id, suggestion_id, verdict, corrected_issue_id, comment, actor)
                VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT (tenant_id, suggestion_id) DO UPDATE SET verdict = EXCLUDED.verdict,
                    corrected_issue_id = EXCLUDED.corrected_issue_id, comment = EXCLUDED.comment,
                    actor = EXCLUDED.actor, created_at = CURRENT_TIMESTAMP
                """, tenantId, suggestionId, v, corrected ? correctedIssueId : null, comment, actor);
    }

    /** Newest suggestions of the tenant, optionally filtered by status (AUTO_RESOLVED / AUTO_CLASSIFIED / NEEDS_REVIEW). */
    public List<SuggestionRow> list(String tenantId, String status, int size) {
        String st = status == null || status.isBlank() ? null : status.trim().toUpperCase(java.util.Locale.ROOT);
        int limit = Math.max(1, Math.min(size, 200));
        String sql = """
                SELECT s.suggestion_id, s.transaction_id, s.status, s.confidence_score, s.matched_issue_id,
                       s.reasoning, s.suggested_action, s.auto_applied, f.verdict, s.created_at
                FROM resolution_suggestions s
                LEFT JOIN suggestion_feedback f ON f.tenant_id = s.tenant_id AND f.suggestion_id = s.suggestion_id
                WHERE s.tenant_id = ?""" + (st == null ? "" : " AND s.status = ?") + """

                ORDER BY s.created_at DESC NULLS LAST, s.suggestion_id
                LIMIT ?
                """;
        Object[] args = st == null ? new Object[]{tenantId, limit} : new Object[]{tenantId, st, limit};
        return jdbc.query(sql, (rs, i) -> {
            Timestamp ts = rs.getTimestamp("created_at");
            return new SuggestionRow(rs.getString("suggestion_id"), rs.getString("transaction_id"),
                    rs.getString("status"), rs.getDouble("confidence_score"), rs.getString("matched_issue_id"),
                    rs.getString("reasoning"), rs.getString("suggested_action"), rs.getBoolean("auto_applied"),
                    rs.getString("verdict"), ts == null ? null : ts.toInstant());
        }, args);
    }

    public Stats stats(String tenantId) {
        List<TierStats> tiers = jdbc.query(FeedbackSql.TIER_STATS_SQL, (rs, i) ->
                        new Object[]{rs.getString("tenant_id"), rs.getString("tier"), rs.getLong("total"), rs.getLong("accepted")})
                .stream().filter(r -> tenantId.equals(r[0]))
                .map(r -> {
                    long total = (Long) r[2];
                    long accepted = (Long) r[3];
                    return new TierStats((String) r[1], total, accepted, total == 0 ? 0.0 : (double) accepted / total);
                }).toList();
        Double precision = tiers.stream().filter(t -> "AUTO_RESOLVED".equals(t.tier()))
                .map(TierStats::acceptanceRate).findFirst().orElse(null);
        return new Stats(tiers, precision);
    }

    public List<Proposal> proposals(String tenantId) {
        return jdbc.query("SELECT tier, current_threshold, proposed_threshold, observed_precision, sample_size, created_at "
                        + "FROM threshold_proposals WHERE tenant_id = ? ORDER BY created_at DESC LIMIT 50",
                (rs, i) -> {
                    Timestamp ts = rs.getTimestamp("created_at");
                    return new Proposal(rs.getString("tier"), rs.getDouble("current_threshold"),
                            rs.getDouble("proposed_threshold"), rs.getDouble("observed_precision"),
                            rs.getInt("sample_size"), ts == null ? null : ts.toInstant());
                }, tenantId);
    }
}
