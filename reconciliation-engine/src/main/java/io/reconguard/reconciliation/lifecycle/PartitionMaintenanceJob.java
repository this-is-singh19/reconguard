package io.reconguard.reconciliation.lifecycle;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * G2.6: keeps monthly partitions of {@code reconciliation_failures} created ahead of time (SQL function
 * {@code ensure_monthly_partitions}, V23). Runs at startup and daily. An insert past the last partition would land in the
 * DEFAULT partition, which then blocks creating that month's partition, so the look-ahead matters.
 */
@Slf4j
@Component
public class PartitionMaintenanceJob {

    static final String SQL = "SELECT ensure_monthly_partitions(CAST(? AS regclass), 0, ?)";
    static final String TABLE = "reconciliation_failures";

    private final JdbcTemplate jdbc;
    private final int monthsAhead;

    public PartitionMaintenanceJob(JdbcTemplate jdbc,
                                   @Value("${reconguard.partitions.months-ahead:3}") int monthsAhead) {
        this.jdbc = jdbc;
        this.monthsAhead = monthsAhead;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        ensure();
    }

    @Scheduled(cron = "${reconguard.partitions.cron:0 5 0 * * *}")
    public void ensure() {
        try {
            Integer created = jdbc.queryForObject(SQL, Integer.class, TABLE, monthsAhead);
            if (created != null && created > 0) {
                log.info("Created {} new monthly partitions of {}", created, TABLE);
            }
        } catch (RuntimeException e) {
            // e.g. the table is not partitioned (profile without V23) or a default-partition conflict
            log.warn("Partition maintenance for {} failed: {}", TABLE, e.getMessage());
        }
    }
}
