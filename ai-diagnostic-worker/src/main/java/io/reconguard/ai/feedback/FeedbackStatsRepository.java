package io.reconguard.ai.feedback;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;

/** G4.3: reads suggestion_feedback joined to the suggestion it judged; writes calibration proposals. */
@Repository
public class FeedbackStatsRepository {

    /** Acceptance per tenant and tier (suggestion status). Shared with the engine's stats endpoint. */
    public static final String TIER_STATS_SQL = """
            SELECT s.tenant_id, s.status AS tier, COUNT(*) AS total,
                   SUM(CASE WHEN f.verdict = 'ACCEPTED' THEN 1 ELSE 0 END) AS accepted
            FROM suggestion_feedback f
            JOIN resolution_suggestions s ON s.suggestion_id = f.suggestion_id AND s.tenant_id = f.tenant_id
            GROUP BY s.tenant_id, s.status
            """;

    public record TierStat(String tenantId, String tier, long total, long accepted) {
        public double acceptanceRate() {
            return total == 0 ? 0.0 : (double) accepted / total;
        }
    }

    private final JdbcTemplate jdbc;

    public FeedbackStatsRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<TierStat> tierStats() {
        return jdbc.query(TIER_STATS_SQL, (rs, i) ->
                new TierStat(rs.getString("tenant_id"), rs.getString("tier"), rs.getLong("total"), rs.getLong("accepted")));
    }

    public List<String> tenantsWithFeedback() {
        return jdbc.queryForList("SELECT DISTINCT tenant_id FROM suggestion_feedback", String.class);
    }

    /** Vector-classified samples only: rule results carry a fixed score and say nothing about cut-offs. */
    public List<ThresholdCalibrator.Sample> vectorSamples(String tenantId) {
        return jdbc.query("""
                SELECT s.confidence_score, (f.verdict = 'ACCEPTED') AS accepted
                FROM suggestion_feedback f
                JOIN resolution_suggestions s ON s.suggestion_id = f.suggestion_id AND s.tenant_id = f.tenant_id
                WHERE f.tenant_id = ? AND s.classifier = 'VECTOR'
                """, (rs, i) -> new ThresholdCalibrator.Sample(rs.getDouble("confidence_score"), rs.getBoolean("accepted")),
                tenantId);
    }

    public void saveProposal(String tenantId, String tier, double current, double proposed, double precision, int samples) {
        jdbc.update("INSERT INTO threshold_proposals (tenant_id, tier, current_threshold, proposed_threshold, "
                        + "observed_precision, sample_size) VALUES (?, ?, ?, ?, ?, ?)",
                tenantId, tier, current, proposed, precision, samples);
    }
}
