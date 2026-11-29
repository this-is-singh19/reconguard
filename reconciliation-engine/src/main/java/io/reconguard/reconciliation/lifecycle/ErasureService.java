package io.reconguard.reconciliation.lifecycle;

import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * G2.6: GDPR erasure by pseudonymisation of one subject reference (an order id or correlation key) inside one tenant.
 * <ul>
 *   <li>Identifier fields ({@code order_id}, {@code correlation_key}) are replaced by one random token, consistent across
 *       tables and not stored anywhere, so the link to the person cannot be rebuilt.</li>
 *   <li>Free-text and derived fields are cleared: {@code raw_payload_context}, the failure's embedding, the AI suggestion's
 *       reasoning and action.</li>
 *   <li>Archived copies and already-published outbox rows for the subject are deleted.</li>
 *   <li>Amounts, currencies, timestamps and transaction ids stay: they are accounting records that other law requires us to
 *       keep, and they identify no person without the cleared fields.</li>
 * </ul>
 * Not covered, by design: messages still inside Kafka retention and Redis keys. Their lifetime is bounded by topic
 * retention and TTL (see ADR 0033). Idempotent: a second call finds nothing under the old reference.
 */
@Slf4j
@Service
public class ErasureService {

    private final JdbcTemplate jdbc;

    public ErasureService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public Map<String, Integer> erase(String tenantId, String subjectReference) {
        if (subjectReference == null || subjectReference.isBlank()) {
            throw new IllegalArgumentException("subjectReference is required");
        }
        String subject = subjectReference.strip();
        String token = "erased-" + UUID.randomUUID();
        Map<String, Integer> counts = new LinkedHashMap<>();

        // Archived copies first: they are found through the live and archived transaction rows of the subject.
        counts.put("archived_suggestions", jdbc.update(
                "DELETE FROM archived_records s WHERE s.tenant_id = ? AND s.source_table = 'resolution_suggestions' "
                        + "AND s.payload->>'transaction_id' IN (SELECT a.record_id FROM archived_records a WHERE a.tenant_id = ? "
                        + "AND a.source_table = 'transactions' AND (a.payload->>'order_id' = ? OR a.payload->>'correlation_key' = ?))",
                tenantId, tenantId, subject, subject));
        counts.put("archived_records", jdbc.update(
                "DELETE FROM archived_records WHERE tenant_id = ? AND source_table <> 'resolution_suggestions' "
                        + "AND (payload->>'order_id' = ? OR payload->>'correlation_key' = ?)",
                tenantId, subject, subject));

        counts.put("transactions", jdbc.update(
                "UPDATE transactions SET "
                        + "order_id = CASE WHEN order_id = ? THEN ? ELSE order_id END, "
                        + "correlation_key = ? WHERE tenant_id = ? AND (order_id = ? OR correlation_key = ?)",
                subject, token, token, tenantId, subject, subject));
        counts.put("pending_legs", jdbc.update(
                "UPDATE pending_legs SET correlation_key = ? WHERE tenant_id = ? AND correlation_key = ?",
                token, tenantId, subject));
        counts.put("match_groups", jdbc.update(
                "UPDATE match_groups SET correlation_key = ? WHERE tenant_id = ? AND correlation_key = ?",
                token, tenantId, subject));
        counts.put("reconciliation_failures", jdbc.update(
                "UPDATE reconciliation_failures SET order_id = ?, raw_payload_context = '{\"erased\":true}', "
                        + "context_embedding = NULL WHERE tenant_id = ? AND (order_id = ? "
                        + "OR transaction_id IN (SELECT transaction_id FROM transactions WHERE tenant_id = ? AND correlation_key = ?))",
                token, tenantId, subject, tenantId, token));
        counts.put("resolution_suggestions", jdbc.update(
                "UPDATE resolution_suggestions SET reasoning = '[erased]', suggested_action = '[erased]' "
                        + "WHERE tenant_id = ? AND transaction_id IN (SELECT transaction_id FROM transactions "
                        + "WHERE tenant_id = ? AND correlation_key = ?)", tenantId, tenantId, token));
        counts.put("outbox_events", jdbc.update(
                "DELETE FROM outbox_events WHERE tenant_id = ? AND published_at IS NOT NULL AND msg_key = ?",
                tenantId, tenantId + ":" + subject));

        int total = counts.values().stream().mapToInt(Integer::intValue).sum();
        jdbc.update("INSERT INTO erasure_log (tenant_id, rows_affected) VALUES (?, ?)", tenantId, total);
        log.info("Erasure done. Tenant: {}, rows affected: {}", tenantId, total);
        return counts;
    }
}
