package io.reconguard.reconciliation.tenant;

import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * PC.2: makes sure a {@code tenants} row exists before the tenant's first leg is persisted
 * ({@code transactions.tenant_id} is a FK). Ingestion already authenticated the tenant (per-tenant webhook
 * secret), so the engine trusts the event and creates the row on first sight (idempotent upsert).
 * Runs in its own committed transaction so the in-memory "known" cache never outlives a rollback.
 */
@Slf4j
@Component
public class TenantProvisioner {

    private final JdbcTemplate jdbc;
    private final Set<String> known = ConcurrentHashMap.newKeySet();

    public TenantProvisioner(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void ensureTenant(String tenantId) {
        if (tenantId == null || tenantId.isBlank() || known.contains(tenantId)) {
            return;
        }
        int inserted = jdbc.update(
                "INSERT INTO tenants (tenant_id, name) VALUES (?, ?) ON CONFLICT (tenant_id) DO NOTHING",
                tenantId, tenantId);
        if (inserted > 0) {
            log.info("Provisioned tenant row on first event. Tenant: {}", tenantId);
        }
        known.add(tenantId);
    }
}
