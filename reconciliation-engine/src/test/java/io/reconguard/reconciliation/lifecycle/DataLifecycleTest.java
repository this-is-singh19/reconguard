package io.reconguard.reconciliation.lifecycle;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * G2.6: SQL sequencing of retention, erasure and partition maintenance. The statements themselves use Postgres features
 * (to_jsonb, jsonb operators, regclass) and are exercised against Postgres only; here the order and the guards are checked.
 */
class DataLifecycleTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);

    private RetentionService retention(boolean archive) {
        return new RetentionService(jdbc, mock(PlatformTransactionManager.class), true, archive, 365, 30, 2, 5);
    }

    private void idsReturned(List<String> ids) {
        when(jdbc.queryForList(anyString(), eq(String.class), any(Object[].class))).thenReturn(ids);
    }

    @Test
    void archivesBeforeDeletingAndDeletesChildrenBeforeTransactions() {
        idsReturned(List.of("a", "b"));

        int n = retention(true).archiveBatch(Instant.parse("2025-01-01T00:00:00Z"));

        assertThat(n).isEqualTo(2);
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc, org.mockito.Mockito.atLeast(7)).update(sql.capture(), any(Object[].class));
        List<String> statements = sql.getAllValues();
        assertThat(statements).hasSize(7);
        assertThat(statements.subList(0, 4)).allMatch(s -> s.startsWith("INSERT INTO archived_records"));
        assertThat(statements.get(4)).startsWith("DELETE FROM reconciliation_failures");
        assertThat(statements.get(5)).startsWith("DELETE FROM match_groups");
        assertThat(statements.get(6)).startsWith("DELETE FROM transactions");
    }

    @Test
    void archiveDisabledOnlyDeletes() {
        idsReturned(List.of("a"));
        retention(false).archiveBatch(Instant.now());
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc, atLeastOnce()).update(sql.capture(), any(Object[].class));
        assertThat(sql.getAllValues()).noneMatch(s -> s.contains("archived_records")).hasSize(3);
    }

    @Test
    void nothingDueMeansNoWrites() {
        idsReturned(List.of());
        assertThat(retention(true).archiveBatch(Instant.now())).isZero();
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    @Test
    void selectionOnlyTakesFinishedLegsAndSkipsLocked() {
        idsReturned(List.of());
        retention(true).archiveBatch(Instant.now());
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Object[]> args = ArgumentCaptor.forClass(Object[].class);
        verify(jdbc).queryForList(sql.capture(), eq(String.class), args.capture());
        assertThat(sql.getValue()).contains("FOR UPDATE SKIP LOCKED").doesNotContain("UNRESOLVED");
        assertThat(args.getValue()).contains("MATCHED", "LATE_MATCHED", "RESOLVED", "FAILED").doesNotContain("UNRESOLVED");
    }

    @Test
    void erasureClearsPiiFieldsInEveryTableAndLogsWithoutTheSubject() {
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);
        Map<String, Integer> counts = new ErasureService(jdbc).erase("t1", "order-42");

        assertThat(counts).containsKeys("transactions", "pending_legs", "match_groups", "reconciliation_failures",
                "resolution_suggestions", "archived_records", "archived_suggestions", "outbox_events");
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object[]> args = ArgumentCaptor.forClass(Object[].class);
        verify(jdbc, org.mockito.Mockito.atLeast(9)).update(sql.capture(), args.capture());
        List<String> statements = sql.getAllValues();
        // archived suggestions are located through the archived transactions, so they must go first
        assertThat(statements.get(0)).contains("resolution_suggestions");
        assertThat(statements.get(1)).contains("source_table <> 'resolution_suggestions'");
        assertThat(statements).anyMatch(s -> s.contains("raw_payload_context") && s.contains("context_embedding = NULL"));
        assertThat(statements).anyMatch(s -> s.contains("reasoning = '[erased]'"));
        int last = statements.size() - 1;
        assertThat(statements.get(last)).startsWith("INSERT INTO erasure_log");
        assertThat(java.util.Arrays.asList(args.getAllValues().get(last))).doesNotContain("order-42");
    }

    @Test
    void erasureRequiresASubject() {
        assertThatThrownBy(() -> new ErasureService(jdbc).erase("t1", " ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ErasureService(jdbc).erase("t1", null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void partitionJobRunsTheFunctionAndSwallowsErrors() {
        PartitionMaintenanceJob job = new PartitionMaintenanceJob(jdbc, 3);
        when(jdbc.queryForObject(PartitionMaintenanceJob.SQL, Integer.class, "reconciliation_failures", 3)).thenReturn(1);
        job.ensure();
        verify(jdbc).queryForObject(PartitionMaintenanceJob.SQL, Integer.class, "reconciliation_failures", 3);

        when(jdbc.queryForObject(anyString(), eq(Integer.class), any(Object[].class)))
                .thenThrow(new org.springframework.dao.DataAccessResourceFailureException("not partitioned"));
        job.ensure(); // must not throw
    }
}
