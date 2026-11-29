package io.reconguard.reconciliation.tenant;

import io.reconguard.common.multitenancy.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.time.Instant;
import java.util.Map;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** G1.7: the per-transaction RLS settings. The SQL policies themselves are covered by TenantRowLevelSecurityIT (Docker). */
class TenantRlsJpaDialectTest {

    private final TenantRlsJpaDialect dialect = new TenantRlsJpaDialect();

    @AfterEach
    void clear() {
        TenantContext.clear();
        SecurityContextHolder.clearContext();
    }

    private Connection connection(String product, PreparedStatement ps) throws Exception {
        Connection c = mock(Connection.class);
        DatabaseMetaData md = mock(DatabaseMetaData.class);
        when(md.getDatabaseProductName()).thenReturn(product);
        when(c.getMetaData()).thenReturn(md);
        when(c.prepareStatement(TenantRlsJpaDialect.SET_SQL)).thenReturn(ps);
        return c;
    }

    @Test
    void setsTenantFromContextAndSystemScopeOff() throws Exception {
        PreparedStatement ps = mock(PreparedStatement.class);
        TenantContext.setTenantId("tenant-a");

        dialect.applyScope(connection("PostgreSQL", ps));

        verify(ps).setString(1, "tenant-a");
        verify(ps).setString(2, "off");
        verify(ps).execute();
    }

    @Test
    void noTenantMeansEmptyValueSoNoRowMatches() throws Exception {
        PreparedStatement ps = mock(PreparedStatement.class);

        dialect.applyScope(connection("PostgreSQL", ps));

        verify(ps).setString(1, "");
        verify(ps).setString(2, "off");
    }

    @Test
    void managementRequestsUseTheJwtTenantClaim() throws Exception {
        PreparedStatement ps = mock(PreparedStatement.class);
        Jwt jwt = new Jwt("t", Instant.now(), Instant.now().plusSeconds(60), Map.of("alg", "HS256"),
                Map.of("tenantId", "tenant-jwt"));
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));

        dialect.applyScope(connection("PostgreSQL", ps));

        verify(ps).setString(1, "tenant-jwt");
    }

    @Test
    void contextTenantWinsOverJwt() throws Exception {
        PreparedStatement ps = mock(PreparedStatement.class);
        TenantContext.setTenantId("tenant-ctx");
        Jwt jwt = new Jwt("t", Instant.now(), Instant.now().plusSeconds(60), Map.of("alg", "HS256"),
                Map.of("tenantId", "tenant-jwt"));
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));

        dialect.applyScope(connection("PostgreSQL", ps));

        verify(ps).setString(1, "tenant-ctx");
    }

    @Test
    void systemScopeIsOnlyActiveInsideRun() throws Exception {
        PreparedStatement inside = mock(PreparedStatement.class);
        SystemScope.run(() -> {
            try {
                dialect.applyScope(connection("PostgreSQL", inside));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        verify(inside).setString(2, "on");

        PreparedStatement after = mock(PreparedStatement.class);
        dialect.applyScope(connection("PostgreSQL", after));
        verify(after).setString(2, "off");
    }

    @Test
    void nonPostgresDatabasesAreLeftAlone() throws Exception {
        PreparedStatement ps = mock(PreparedStatement.class);
        Connection c = connection("H2", ps);

        dialect.applyScope(c);

        verify(c, never()).prepareStatement(TenantRlsJpaDialect.SET_SQL);
    }
}
