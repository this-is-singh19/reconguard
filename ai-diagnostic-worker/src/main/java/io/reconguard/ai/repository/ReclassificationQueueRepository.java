package io.reconguard.ai.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;

/** G3.3: failures parked because the embedding provider was unavailable. Plain SQL; the engine owns the schema (V24). */
@Repository
public class ReclassificationQueueRepository {

    public record Queued(long id, String tenantId, String transactionId, String payload, int attempts) {
    }

    private final JdbcTemplate jdbc;

    public ReclassificationQueueRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Parks (or re-parks) a failure. Re-parking bumps attempts and pushes the next attempt out with a capped back-off. */
    public void enqueue(String tenantId, String transactionId, String payload, String reason) {
        jdbc.update("""
                INSERT INTO reclassification_queue (tenant_id, transaction_id, payload, reason, status, attempts, next_attempt_at)
                VALUES (?, ?, ?, ?, 'PENDING', 0, now() + interval '30 seconds')
                ON CONFLICT (tenant_id, transaction_id) DO UPDATE SET
                    attempts = reclassification_queue.attempts + 1,
                    status = 'PENDING',
                    reason = EXCLUDED.reason,
                    next_attempt_at = now() + (LEAST(POWER(2, reclassification_queue.attempts + 1), 20) * interval '30 seconds')
                """, tenantId, transactionId, payload, reason);
    }

    public List<Queued> due(int limit) {
        return jdbc.query("""
                SELECT id, tenant_id, transaction_id, payload, attempts FROM reclassification_queue
                WHERE status = 'PENDING' AND next_attempt_at <= now()
                ORDER BY next_attempt_at LIMIT ?
                """, (rs, i) -> new Queued(rs.getLong("id"), rs.getString("tenant_id"),
                rs.getString("transaction_id"), rs.getString("payload"), rs.getInt("attempts")), limit);
    }

    public void markDone(String tenantId, String transactionId) {
        jdbc.update("DELETE FROM reclassification_queue WHERE tenant_id = ? AND transaction_id = ?",
                tenantId, transactionId);
    }

    public void markExhausted(long id) {
        jdbc.update("UPDATE reclassification_queue SET status = 'EXHAUSTED' WHERE id = ?", id);
    }

    public long pendingCount() {
        Long n = jdbc.queryForObject("SELECT count(*) FROM reclassification_queue WHERE status = 'PENDING'", Long.class);
        return n == null ? 0 : n;
    }
}
