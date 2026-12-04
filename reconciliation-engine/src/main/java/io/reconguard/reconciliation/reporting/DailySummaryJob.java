package io.reconguard.reconciliation.reporting;

import io.reconguard.reconciliation.repository.TransactionRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.TreeMap;

/** G5.8: daily per-tenant summary (leg counts by status for the previous UTC day), emitted as a structured log line. */
@Slf4j
@Component
public class DailySummaryJob {

    private final TransactionRepository transactions;

    public DailySummaryJob(TransactionRepository transactions) {
        this.transactions = transactions;
    }

    @Scheduled(cron = "${reconguard.reporting.daily-summary-cron:0 10 0 * * *}", zone = "UTC")
    public void runForYesterday() {
        summarize(LocalDate.now(ZoneOffset.UTC).minusDays(1));
    }

    /** Returns tenant -> status -> count for the UTC day and logs one line per tenant. */
    public Map<String, Map<String, Long>> summarize(LocalDate day) {
        Instant from = day.atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant to = day.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();
        Map<String, Map<String, Long>> out = new TreeMap<>();
        for (Object[] row : transactions.countByTenantAndStatusBetween(from, to)) {
            out.computeIfAbsent(String.valueOf(row[0]), k -> new TreeMap<>())
                    .merge(String.valueOf(row[1]), ((Number) row[2]).longValue(), Long::sum);
        }
        out.forEach((tenant, byStatus) -> log.info("daily-summary day={} tenant={} total={} byStatus={}", day, tenant,
                byStatus.values().stream().mapToLong(Long::longValue).sum(), byStatus));
        return out;
    }
}
