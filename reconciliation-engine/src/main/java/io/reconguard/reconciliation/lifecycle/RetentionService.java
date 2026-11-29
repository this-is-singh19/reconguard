package io.reconguard.reconciliation.lifecycle;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import io.reconguard.reconciliation.tenant.SystemScope;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * G2.6: retention and archival. Disabled by default (it deletes data): set {@code reconguard.retention.enabled=true}.
 * <ul>
 *   <li>Finished legs (MATCHED, LATE_MATCHED, RESOLVED, FAILED) with event time older than {@code transactions-days}
 *       are, in batches and one transaction per batch, copied as JSON to {@code archived_records} (with their AI
 *       suggestions, failure rows and match groups) and then deleted. Deleting the leg cascades to
 *       {@code pending_legs} and {@code resolution_suggestions}. UNRESOLVED legs are never touched.</li>
 *   <li>{@code archive-enabled=false} deletes without copying (for tenants whose contract says so).</li>
 *   <li>{@code inbox_messages} older than {@code inbox-days} are deleted. Keep it above the raw topic retention and the
 *       longest replay window, or a re-delivered message could be processed twice.</li>
 * </ul>
 * Runs in system scope (cross-tenant). A batch that fails rolls back as a whole; the next run retries.
 */
@Slf4j
@Service
public class RetentionService {

    static final List<String> FINISHED = List.of("MATCHED", "LATE_MATCHED", "RESOLVED", "FAILED");

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final boolean enabled;
    private final boolean archive;
    private final Duration transactionsRetention;
    private final Duration inboxRetention;
    private final int batchSize;
    private final int maxBatches;

    public RetentionService(JdbcTemplate jdbc, PlatformTransactionManager transactionManager,
                            @Value("${reconguard.retention.enabled:false}") boolean enabled,
                            @Value("${reconguard.retention.archive-enabled:true}") boolean archive,
                            @Value("${reconguard.retention.transactions-days:365}") long transactionsDays,
                            @Value("${reconguard.retention.inbox-days:30}") long inboxDays,
                            @Value("${reconguard.retention.batch-size:500}") int batchSize,
                            @Value("${reconguard.retention.max-batches-per-run:20}") int maxBatches) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(transactionManager);
        this.enabled = enabled;
        this.archive = archive;
        this.transactionsRetention = Duration.ofDays(transactionsDays);
        this.inboxRetention = Duration.ofDays(inboxDays);
        this.batchSize = batchSize;
        this.maxBatches = maxBatches;
    }

    public record RetentionResult(int legsArchived, int inboxDeleted) {
    }

    @Scheduled(cron = "${reconguard.retention.cron:0 15 3 * * *}")
    public void scheduledRun() {
        if (!enabled) {
            return;
        }
        try {
            run(Instant.now());
        } catch (RuntimeException e) {
            log.error("Retention run failed; it will be retried on the next schedule", e);
        }
    }

    public RetentionResult run(Instant now) {
        int legs = 0;
        int[] inbox = new int[1];
        for (int i = 0; i < maxBatches; i++) {
            int[] batch = new int[1];
            SystemScope.run(() -> tx.executeWithoutResult(s -> batch[0] = archiveBatch(now.minus(transactionsRetention))));
            legs += batch[0];
            if (batch[0] < batchSize) {
                break;
            }
        }
        SystemScope.run(() -> tx.executeWithoutResult(s -> inbox[0] = jdbc.update(
                "DELETE FROM inbox_messages WHERE processed_at < ?", java.sql.Timestamp.from(now.minus(inboxRetention)))));
        log.info("Retention run done: {} legs {}, {} inbox rows deleted", legs, archive ? "archived" : "deleted", inbox[0]);
        return new RetentionResult(legs, inbox[0]);
    }

    /** One batch; returns the number of legs removed. */
    int archiveBatch(Instant cutoff) {
        String statusList = String.join(",", Collections.nCopies(FINISHED.size(), "?"));
        List<Object> args = new ArrayList<>(FINISHED);
        args.add(java.sql.Timestamp.from(cutoff));
        args.add(batchSize);
        List<String> ids = jdbc.queryForList("SELECT transaction_id FROM transactions WHERE status IN (" + statusList
                + ") AND event_timestamp < ? ORDER BY event_timestamp LIMIT ? FOR UPDATE SKIP LOCKED", String.class, args.toArray());
        if (ids.isEmpty()) {
            return 0;
        }
        String in = String.join(",", Collections.nCopies(ids.size(), "?"));
        Object[] idArgs = ids.toArray();
        if (archive) {
            jdbc.update("INSERT INTO archived_records (source_table, tenant_id, record_id, payload) "
                    + "SELECT 'transactions', tenant_id, transaction_id, to_jsonb(t) FROM transactions t WHERE transaction_id IN (" + in + ")", idArgs);
            jdbc.update("INSERT INTO archived_records (source_table, tenant_id, record_id, payload) "
                    + "SELECT 'resolution_suggestions', tenant_id, suggestion_id, to_jsonb(s) FROM resolution_suggestions s WHERE transaction_id IN (" + in + ")", idArgs);
            jdbc.update("INSERT INTO archived_records (source_table, tenant_id, record_id, payload) "
                    + "SELECT 'reconciliation_failures', tenant_id, id::text, to_jsonb(f) FROM reconciliation_failures f WHERE transaction_id IN (" + in + ")", idArgs);
            jdbc.update("INSERT INTO archived_records (source_table, tenant_id, record_id, payload) "
                    + "SELECT 'match_groups', tenant_id, group_id::text, to_jsonb(g) FROM match_groups g WHERE anchor_transaction_id IN (" + in + ")", idArgs);
        }
        jdbc.update("DELETE FROM reconciliation_failures WHERE transaction_id IN (" + in + ")", idArgs);
        jdbc.update("DELETE FROM match_groups WHERE anchor_transaction_id IN (" + in + ")", idArgs);
        jdbc.update("DELETE FROM transactions WHERE transaction_id IN (" + in + ")", idArgs);
        return ids.size();
    }
}
