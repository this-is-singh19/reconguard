package io.reconguard.reconciliation.management.service;

import io.reconguard.reconciliation.audit.AuditService;
import io.reconguard.reconciliation.management.service.ManagementExceptions.ConflictException;
import io.reconguard.reconciliation.management.service.ManagementExceptions.NotFoundException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/**
 * G4.4: undo of an auto-applied suggestion. Reopens the failure, downgrades the suggestion to AUTO_CLASSIFIED (a human
 * decides next) and writes an audit entry. Tenant comes from the caller's token.
 */
@Service
public class AutoResolveUndoService {

    private final JdbcTemplate jdbc;
    private final AuditService audit;

    public AutoResolveUndoService(JdbcTemplate jdbc, AuditService audit) {
        this.jdbc = jdbc;
        this.audit = audit;
    }

    @Transactional
    public void undo(String tenantId, String suggestionId, String actor, String reason) {
        List<Object[]> rows = jdbc.query(
                "SELECT auto_applied, failure_id FROM resolution_suggestions WHERE suggestion_id = ? AND tenant_id = ?",
                (rs, i) -> new Object[]{rs.getBoolean("auto_applied"), rs.getObject("failure_id", UUID.class)},
                suggestionId, tenantId);
        if (rows.isEmpty()) {
            throw new NotFoundException("Suggestion " + suggestionId + " not found");
        }
        if (!(Boolean) rows.get(0)[0]) {
            throw new ConflictException("Suggestion " + suggestionId + " was not auto-applied");
        }
        UUID failureId = (UUID) rows.get(0)[1];
        if (failureId != null) {
            jdbc.update("UPDATE reconciliation_failures SET resolved = FALSE WHERE id = ? AND tenant_id = ?", failureId, tenantId);
        }
        jdbc.update("UPDATE resolution_suggestions SET auto_applied = FALSE, status = 'AUTO_CLASSIFIED' "
                + "WHERE suggestion_id = ? AND tenant_id = ?", suggestionId, tenantId);
        audit.record(tenantId, actor, "AUTO_RESOLVE_UNDONE", "resolution_suggestion", suggestionId, reason);
    }
}
