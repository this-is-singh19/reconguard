package io.reconguard.reconciliation.lifecycle;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * G2.6: verifies V22/V23 and the retention, erasure and partition SQL against real Postgres (pgvector) with the real
 * Flyway migrations. Needs Docker. Runs as the container superuser, so RLS is bypassed (RLS itself: TenantRowLevelSecurityIT).
 */
class DataLifecyclePostgresIT {

    static final PostgreSQLContainer<?> PG = new PostgreSQLContainer<>(
            DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"))
            .withDatabaseName("lifecycle_it").withUsername("lc_admin").withPassword("lc_pass");

    static JdbcTemplate jdbc;
    static DataSourceTransactionManager txm;

    @BeforeAll
    static void migrate() {
        PG.start();
        Flyway.configure().dataSource(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword())
                .locations("classpath:db/migration").load().migrate();
        DriverManagerDataSource ds = new DriverManagerDataSource(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword());
        jdbc = new JdbcTemplate(ds);
        txm = new DataSourceTransactionManager(ds);
        jdbc.update("INSERT INTO tenants (tenant_id, name) VALUES ('lc-a','a') ON CONFLICT DO NOTHING");
    }

    @AfterAll
    static void stop() {
        PG.stop();
    }

    private void tx(String id, String order, String status, Instant ts) {
        jdbc.update("INSERT INTO transactions (transaction_id, tenant_id, order_id, correlation_key, amount, currency, type, status, event_timestamp) "
                + "VALUES (?, 'lc-a', ?, ?, 10, 'USD', 'ORDER', ?, ?)", id, order, order, status, java.sql.Timestamp.from(ts));
    }

    private void failure(String id, String order, String txId) {
        jdbc.update("INSERT INTO reconciliation_failures (id, tenant_id, order_id, failure_reason, raw_payload_context, transaction_id) "
                + "VALUES (?::uuid, 'lc-a', ?, 'NO_MATCH', '{\"pii\":\"x\"}', ?)", id, order, txId);
    }

    @Test
    void failuresTableIsPartitionedAndMaintenanceIsIdempotent() {
        String kind = jdbc.queryForObject("SELECT relkind::text FROM pg_class WHERE relname = 'reconciliation_failures'", String.class);
        assertThat(kind).isEqualTo("p");
        int first = jdbc.queryForObject("SELECT ensure_monthly_partitions('reconciliation_failures'::regclass, 0, 6)", Integer.class);
        assertThat(first).isGreaterThan(0);
        int second = jdbc.queryForObject("SELECT ensure_monthly_partitions('reconciliation_failures'::regclass, 0, 6)", Integer.class);
        assertThat(second).isZero();
        failure("00000000-0000-0000-0000-0000000000a1", "ord-p", null);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM reconciliation_failures WHERE order_id = 'ord-p'", Integer.class)).isEqualTo(1);
    }

    @Test
    void retentionArchivesThenDeletesFinishedLegsOnly() {
        Instant old = Instant.now().minusSeconds(400L * 86400);
        tx("ret-old", "ord-ret", "MATCHED", old);
        tx("ret-open", "ord-ret2", "UNRESOLVED", old);
        failure("00000000-0000-0000-0000-0000000000b1", "ord-ret", "ret-old");

        RetentionService svc = new RetentionService(jdbc, txm, true, true, 365, 30, 100, 5);
        RetentionService.RetentionResult r = svc.run(Instant.now());

        assertThat(r.legsArchived()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM transactions WHERE transaction_id = 'ret-old'", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM transactions WHERE transaction_id = 'ret-open'", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM archived_records WHERE source_table = 'transactions' AND record_id = 'ret-old'", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM archived_records WHERE source_table = 'reconciliation_failures' AND tenant_id = 'lc-a'", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM reconciliation_failures WHERE order_id = 'ord-ret'", Integer.class)).isZero();
    }

    @Test
    void erasurePseudonymisesAndClearsSubject() {
        tx("er-1", "ord-er", "FAILED", Instant.now());
        failure("00000000-0000-0000-0000-0000000000c1", "ord-er", "er-1");
        jdbc.update("INSERT INTO archived_records (source_table, tenant_id, record_id, payload) VALUES ('transactions','lc-a','old-er','{\"order_id\":\"ord-er\"}'::jsonb)");

        Map<String, Integer> counts = new ErasureService(jdbc).erase("lc-a", "ord-er");

        assertThat(counts.get("transactions")).isEqualTo(1);
        assertThat(counts.get("reconciliation_failures")).isEqualTo(1);
        assertThat(counts.get("archived_records")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM transactions WHERE order_id = 'ord-er' OR correlation_key = 'ord-er'", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT raw_payload_context FROM reconciliation_failures WHERE transaction_id = 'er-1'", String.class)).contains("erased");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM erasure_log WHERE tenant_id = 'lc-a'", Integer.class)).isEqualTo(1);
        assertThat(new ErasureService(jdbc).erase("lc-a", "ord-er").get("transactions")).isZero();
    }
}
