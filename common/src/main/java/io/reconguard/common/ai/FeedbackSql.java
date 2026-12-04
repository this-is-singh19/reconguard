package io.reconguard.common.ai;

/** SQL shared by the AI worker (calibration) and the engine (stats endpoint). */
public final class FeedbackSql {

    private FeedbackSql() {
    }

    /** Acceptance per tenant and tier (suggestion status). */
    public static final String TIER_STATS_SQL = """
            SELECT s.tenant_id, s.status AS tier, COUNT(*) AS total,
                   SUM(CASE WHEN f.verdict = 'ACCEPTED' THEN 1 ELSE 0 END) AS accepted
            FROM suggestion_feedback f
            JOIN resolution_suggestions s ON s.suggestion_id = f.suggestion_id AND s.tenant_id = f.tenant_id
            GROUP BY s.tenant_id, s.status
            """;
}
