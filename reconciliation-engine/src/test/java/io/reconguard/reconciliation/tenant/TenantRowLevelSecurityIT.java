package io.reconguard.reconciliation.tenant;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * G1.7: proves the V17 policies against real Postgres: no tenant context returns nothing, each tenant sees only its
 * own rows, system scope sees all, and a write for another tenant is rejected. Runs the real Flyway migrations.
 * Needs Docker. The container user is a superuser (bypasses RLS), so the test switches to a plain role.
 */
class TenantRowLevelSecurityIT {

    static final PostgreSQLContainer<?> PG = new PostgreSQLContainer<>(
            DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"))
            .withDatabaseName("rls_it").withUsername("rls_admin").withPassword("rls_pass");

    @BeforeAll
    static void migrate() throws Exception {
        PG.start();
        Flyway.configure().dataSource(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword())
                .locations("classpath:db/migration").load().migrate();
        try (Connection c = DriverManager.getConnection(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword());
             Statement st = c.createStatement()) {
            st.execute("INSERT INTO tenants (tenant_id, name) VALUES ('rls-a','a'), ('rls-b','b') ON CONFLICT DO NOTHING");
            st.execute("INSERT INTO transactions (transaction_id, tenant_id, order_id, amount, currency, type, status, event_timestamp) "
                    + "VALUES ('rls-tx-a','rls-a','o1',1,'USD','ORDER','UNRESOLVED',now()), "
                    + "('rls-tx-b','rls-b','o2',1,'USD','ORDER','UNRESOLVED',now())");
            st.execute("DO $$ BEGIN IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname='rls_app') THEN "
                    + "CREATE ROLE rls_app LOGIN PASSWORD 'rls_app'; END IF; END $$");
            st.execute("GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO rls_app");
        }
    }

    @AfterAll
    static void stop() {
        PG.stop();
    }

    private Connection app() throws Exception {
        Connection c = DriverManager.getConnection(PG.getJdbcUrl(), "rls_app", "rls_app");
        c.setAutoCommit(false);
        return c;
    }

    private int count(Connection c) throws Exception {
        try (Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM transactions WHERE transaction_id LIKE 'rls-tx-%'")) {
            rs.next();
            return rs.getInt(1);
        }
    }

    private void scope(Connection c, String tenant, String system) throws Exception {
        try (var ps = c.prepareStatement(TenantRlsJpaDialect.SET_SQL)) {
            ps.setString(1, tenant);
            ps.setString(2, system);
            ps.execute();
        }
    }

    @Test
    void queryWithoutTenantContextReturnsNothing() throws Exception {
        try (Connection c = app()) {
            assertEquals(0, count(c));
        }
    }

    @Test
    void eachTenantSeesOnlyItsOwnRows() throws Exception {
        try (Connection c = app()) {
            scope(c, "rls-a", "off");
            assertEquals(1, count(c));
            c.rollback();
            scope(c, "rls-b", "off");
            assertEquals(1, count(c));
        }
    }

    @Test
    void systemScopeSeesAllTenants() throws Exception {
        try (Connection c = app()) {
            scope(c, "", "on");
            assertEquals(2, count(c));
        }
    }

    @Test
    void writeForAnotherTenantIsRejected() throws Exception {
        try (Connection c = app()) {
            scope(c, "rls-a", "off");
            assertThrows(java.sql.SQLException.class, () -> {
                try (Statement st = c.createStatement()) {
                    st.execute("INSERT INTO transactions (transaction_id, tenant_id, order_id, amount, currency, type, status, event_timestamp) "
                            + "VALUES ('rls-tx-x','rls-b','o3',1,'USD','ORDER','UNRESOLVED',now())");
                }
            });
        }
    }
}
