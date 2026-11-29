package io.reconguard.reconciliation.tenant.config;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

/** G2.3: raw access to {@code tenants.config} (JSONB). Postgres only; the column is read and written as text. */
@Repository
public class TenantConfigRepository {

    private final JdbcTemplate jdbc;

    public TenantConfigRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** JSON text of the tenant's config, empty when the tenant row or the config is absent. */
    public Optional<String> findJson(String tenantId) {
        List<String> rows = jdbc.queryForList(
                "SELECT CAST(config AS TEXT) FROM tenants WHERE tenant_id = ?", String.class, tenantId);
        return rows.stream().filter(j -> j != null && !j.isBlank() && !"{}".equals(j.strip())).findFirst();
    }

    /** Returns false when the tenant row does not exist. */
    public boolean saveJson(String tenantId, String json) {
        return jdbc.update("UPDATE tenants SET config = CAST(? AS JSONB), updated_at = CURRENT_TIMESTAMP WHERE tenant_id = ?",
                json, tenantId) > 0;
    }
}
