package io.reconguard.reconciliation.audit;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

/**
 * G5.3: append-only audit trail. Only {@code record} (INSERT) and reads exist; the table rejects UPDATE/DELETE/TRUNCATE
 * at the database (V27). Call from any admin/operator action, e.g. {@code audit.record(tenant, actor, "DLQ_REDRIVE",
 * "dead_letter_event", "42", "reason")}. Reads are always tenant-scoped.
 */
@Service
public class AuditService {

    public static final String SYSTEM_TENANT = "SYSTEM";
    private static final int MAX_DETAILS = 4000;

    private final JdbcTemplate jdbc;

    public AuditService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void record(String tenantId, String actor, String action, String resourceType, String resourceId, String details) {
        if (action == null || action.isBlank()) {
            throw new IllegalArgumentException("action is required");
        }
        String tenant = tenantId == null || tenantId.isBlank() ? SYSTEM_TENANT : tenantId;
        String who = actor == null || actor.isBlank() ? "unknown" : actor;
        String d = details != null && details.length() > MAX_DETAILS ? details.substring(0, MAX_DETAILS) : details;
        jdbc.update("INSERT INTO audit_log (tenant_id, actor, action, resource_type, resource_id, details) "
                + "VALUES (?, ?, ?, ?, ?, ?)", tenant, who, action, resourceType, resourceId, d);
    }

    public void record(String tenantId, String actor, String action) {
        record(tenantId, actor, action, null, null, null);
    }

    /** Most recent entries for a tenant, newest first. */
    public List<Map<String, Object>> recent(String tenantId, int limit) {
        int n = Math.max(1, Math.min(limit, 500));
        return jdbc.queryForList("SELECT id, tenant_id, actor, action, resource_type, resource_id, details, created_at "
                + "FROM audit_log WHERE tenant_id = ? ORDER BY id DESC LIMIT ?", tenantId, n);
    }
}
