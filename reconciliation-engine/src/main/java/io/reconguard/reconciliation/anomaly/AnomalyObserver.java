package io.reconguard.reconciliation.anomaly;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;

/** G4.5: fire-and-forget bridge to the guard. Runs after commit when in a transaction; never throws. */
public final class AnomalyObserver {

    private static final Logger log = LoggerFactory.getLogger(AnomalyObserver.class);

    private AnomalyObserver() {
    }

    public static void outcome(AnomalyDetectionService guard, String tenantId, boolean matched) {
        if (guard == null) {
            return;
        }
        Runnable r = () -> {
            try {
                guard.observeOutcome(tenantId, matched, Instant.now());
            } catch (RuntimeException ex) {
                log.warn("Anomaly guard outcome failed (ignored): {}", ex.toString());
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    r.run();
                }
            });
        } else {
            r.run();
        }
    }
}
