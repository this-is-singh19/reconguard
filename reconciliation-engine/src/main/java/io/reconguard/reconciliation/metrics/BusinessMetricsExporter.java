package io.reconguard.reconciliation.metrics;

import io.reconguard.reconciliation.repository.OutboxEventRepository;
import io.reconguard.reconciliation.repository.TransactionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** G5.5: periodically refreshes DB-derived business gauges (amount at risk, outbox lag). */
@Component
public class BusinessMetricsExporter {

    private static final Logger log = LoggerFactory.getLogger(BusinessMetricsExporter.class);

    private final TransactionRepository transactions;
    private final OutboxEventRepository outbox;
    private final ReconMetrics metrics;

    public BusinessMetricsExporter(TransactionRepository transactions, OutboxEventRepository outbox, ReconMetrics metrics) {
        this.transactions = transactions;
        this.outbox = outbox;
        this.metrics = metrics;
    }

    @Scheduled(fixedDelayString = "${reconguard.metrics.business-refresh-ms:30000}",
            initialDelayString = "${reconguard.metrics.business-refresh-ms:30000}")
    @Transactional(readOnly = true)
    public void refresh() {
        try {
            refreshOnce(Instant.now());
        } catch (RuntimeException e) {
            log.warn("Business metrics refresh failed; gauges keep their last value", e);
        }
    }

    void refreshOnce(Instant now) {
        Map<String, BigDecimal> current = new HashMap<>();
        List<Object[]> rows = transactions.amountAtRisk();
        for (Object[] r : rows) {
            current.put(ReconMetrics.atRiskKey((String) r[0], (String) r[1]), (BigDecimal) r[2]);
        }
        metrics.updateAmountAtRisk(current);
        Instant oldest = outbox.oldestUnpublishedCreatedAt();
        metrics.updateOutbox(outbox.countByPublishedAtIsNull(), oldest == null ? null : Duration.between(oldest, now));
    }
}
