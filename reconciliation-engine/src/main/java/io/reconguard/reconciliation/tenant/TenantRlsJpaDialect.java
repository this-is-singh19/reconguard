package io.reconguard.reconciliation.tenant;

import io.reconguard.common.multitenancy.TenantContext;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceException;
import org.hibernate.Session;
import org.springframework.orm.jpa.vendor.HibernateJpaDialect;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;

/**
 * G1.7: at the start of every JPA transaction, sets the Postgres settings the row-level security policies read:
 * {@code app.tenant_id} and {@code app.system_scope}. Both use {@code set_config(..., true)}, so they are local to the
 * transaction and cannot leak to the next user of a pooled connection.
 * <p>
 * The tenant comes from {@link TenantContext} (Kafka consumers, interceptors) or, for management requests, from the
 * verified JWT {@code tenantId} claim. No tenant means an empty value, which matches no row.
 */
public class TenantRlsJpaDialect extends HibernateJpaDialect {

    static final String JWT_TENANT_CLAIM = "tenantId";
    static final String SET_SQL = "SELECT set_config('app.tenant_id', ?, true), set_config('app.system_scope', ?, true)";

    @Override
    public Object beginTransaction(EntityManager entityManager, TransactionDefinition definition)
            throws PersistenceException, SQLException, TransactionException {
        Object transactionData = super.beginTransaction(entityManager, definition);
        entityManager.unwrap(Session.class).doWork(this::applyScope);
        return transactionData;
    }

    /** Package-visible for tests. Skips databases other than PostgreSQL (e.g. H2 in unit tests). */
    void applyScope(Connection connection) throws SQLException {
        if (!"PostgreSQL".equalsIgnoreCase(connection.getMetaData().getDatabaseProductName())) {
            return;
        }
        try (PreparedStatement ps = connection.prepareStatement(SET_SQL)) {
            String tenant = currentTenant();
            ps.setString(1, tenant == null ? "" : tenant);
            ps.setString(2, SystemScope.isActive() ? "on" : "off");
            ps.execute();
        }
    }

    static String currentTenant() {
        String fromContext = TenantContext.getTenantId();
        if (fromContext != null && !fromContext.isBlank()) {
            return fromContext;
        }
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof Jwt jwt) {
            String claim = jwt.getClaimAsString(JWT_TENANT_CLAIM);
            if (claim != null && !claim.isBlank()) {
                return claim;
            }
        }
        return null;
    }
}
