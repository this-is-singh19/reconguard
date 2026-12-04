package io.reconguard.reconciliation.window;

import io.reconguard.reconciliation.outbox.OutboxService;
import io.reconguard.reconciliation.domain.TransactionRecord;
import io.reconguard.reconciliation.domain.ReconciliationFailure;
import io.reconguard.reconciliation.repository.PendingLegRepository;
import io.reconguard.reconciliation.repository.ReconciliationFailureRepository;
import io.reconguard.reconciliation.repository.TransactionRepository;
import io.reconguard.common.model.TransactionEvent;
import io.reconguard.reconciliation.config.WindowProperties;
import io.reconguard.reconciliation.metrics.ReconMetrics;
import io.reconguard.common.model.MonetaryAmount;
import io.reconguard.common.model.TransactionEventType;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import io.reconguard.reconciliation.tenant.SystemScope;

import java.time.Duration;
import java.util.ArrayList;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Slf4j
@Service
public class WindowUnresolvedTransactionSweeper {

    private final TransactionRepository transactionRepository;
    private final OutboxService outboxService;
    private final ReconciliationFailureRepository failureRepository;
    private final PendingLegRepository pendingLegRepository;

    private static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules();
    private static final String FAILURE_REASON = "Unmatched window expiration";

    private final TransactionTemplate transactionTemplate;
    private final Duration expirationWindow;
    private final ReconMetrics metrics;

    /** G4.5: optional, observe-only anomaly guard. */
    private io.reconguard.reconciliation.anomaly.AnomalyDetectionService anomalyGuard;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setAnomalyGuard(io.reconguard.reconciliation.anomaly.AnomalyDetectionService anomalyGuard) {
        this.anomalyGuard = anomalyGuard;
    }

    public WindowUnresolvedTransactionSweeper(TransactionRepository transactionRepository,
                                              OutboxService outboxService,
                                              ReconciliationFailureRepository failureRepository,
                                              PendingLegRepository pendingLegRepository,
                                              WindowProperties windowProperties,
                                              ReconMetrics metrics,
                                              PlatformTransactionManager transactionManager) {
        this.metrics = metrics;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.expirationWindow = windowProperties.expiry();
        this.failureRepository = failureRepository;
        this.pendingLegRepository = pendingLegRepository;
        this.transactionRepository = transactionRepository;
        this.outboxService = outboxService;
    }

    /**
     * Periodic sweeper job to detect stale unresolved transactions, mark them as FAILED,
     * and emit failure events to Kafka for Phase 3 AI diagnostic processing.
     * <p>
     * A3.7 / G2.1: failure events are written to the outbox in the same DB transaction as the FAILED transition, so
     * the status change and the event commit or roll back together; the relay publishes them afterwards. The transition is status-guarded, so a leg matched
     * concurrently is not failed.
     */
    @Scheduled(fixedDelayString = "${reconguard.sweeper.interval-ms:60000}")
    public void sweepStaleUnresolvedTransactions() {
        long startNanos = System.nanoTime();
        try {
            // G1.7: the sweeper works across tenants, so its transaction runs in system scope. The scope is read when
            // the transaction begins, hence the explicit template instead of @Transactional on this method.
            SystemScope.run(() -> transactionTemplate.executeWithoutResult(status -> doSweep()));
        } finally {
            metrics.sweepDuration(Duration.ofNanos(System.nanoTime() - startNanos));
        }
    }

    private void doSweep() {
        // G1.2: each leg carries its own expires_at (per-gateway SLA). Legacy rows without one use the default window.
        Instant now = Instant.now();
        Instant legacyCutoff = now.minus(expirationWindow);
        log.debug("Executing unresolved transaction sweep at: {}", now);

        List<TransactionRecord> staleRecords = transactionRepository.findStaleUnresolved(now, legacyCutoff);

        if (staleRecords.isEmpty()) {
            return;
        }

        log.info("Found {} stale unresolved transactions eligible for failure transition.", staleRecords.size());

        List<String> staleIds = staleRecords.stream()
                .map(TransactionRecord::getId)
                .toList();

        // 1. Transition database status to FAILED (only rows still UNRESOLVED)
        // A3.12: the select is cross-tenant by design, but each update is scoped to the owning tenant.
        int transitioned = 0;
        Map<String, List<String>> idsByTenant = new LinkedHashMap<>();
        for (TransactionRecord r : staleRecords) {
            idsByTenant.computeIfAbsent(r.getTenantId(), t -> new ArrayList<>()).add(r.getId());
        }
        for (Map.Entry<String, List<String>> e : idsByTenant.entrySet()) {
            transitioned += transactionRepository.markAsFailed(e.getValue(), e.getKey());
        }
        if (transitioned != staleIds.size()) {
            // PC.1: only act on rows that really moved to FAILED. Rows are locked by the select, so this is a
            // safety net; a leg that changed state (e.g. MATCHED) must not get a failure row or event.
            log.warn("Only {} of {} stale legs were still UNRESOLVED; the rest changed state concurrently.",
                    transitioned, staleIds.size());
            java.util.Set<String> failedNow = transactionRepository.findAllById(staleIds).stream()
                    .filter(r -> "FAILED".equals(r.getStatus()))
                    .map(TransactionRecord::getId)
                    .collect(java.util.stream.Collectors.toSet());
            staleRecords = staleRecords.stream().filter(r -> failedNow.contains(r.getId())).toList();
            metrics.sweepOutcome("skipped", staleIds.size() - staleRecords.size());
        }

        // G1.3: a failed leg is no longer pending
        if (!staleRecords.isEmpty()) {
            pendingLegRepository.deleteAllByTransactionIds(staleRecords.stream().map(TransactionRecord::getId).toList());
        }

        // 2. Record the failure rows and outbox events now (same tx); the relay emits to Kafka after commit
        List<TransactionEvent> failures = new ArrayList<>();
        for (TransactionRecord record : staleRecords) {
            Instant timestamp = record.getEventTimestamp() != null
                    ? record.getEventTimestamp()
                    : record.getCreatedAt();

            TransactionEventType type = TransactionEventType.valueOf(record.getType().toUpperCase());

            TransactionEvent event = new TransactionEvent(
                    record.getId(),
                    record.getTenantId(),
                    record.getOrderId(),
                    new MonetaryAmount(record.getAmount(), record.getCurrency()),
                    type,
                    timestamp,
                    record.getGateway(),
                    null,
                    null,
                    null,
                    record.getCorrelationKey()
            );

            recordFailure(record, timestamp);
            failures.add(event);
        }

        metrics.sweepOutcome("failed", failures.size());
        // G2.1: the failure events go to the outbox in this same transaction; OutboxRelay publishes after commit.
        failures.forEach(event -> outboxService.enqueueFailure(event.tenantId(), event, FAILURE_REASON));
        // G4.5: each failed leg is an unmatched outcome (after commit, never blocks the sweep)
        failures.forEach(event -> io.reconguard.reconciliation.anomaly.AnomalyObserver
                .outcome(anomalyGuard, event.tenantId(), false));

        log.info("Successfully swept and transitioned {} unresolved transactions to FAILED state.", staleRecords.size());
    }

    /** Persists the failure row (A2.8) unless one already exists for (tenant, transaction). */
    private void recordFailure(TransactionRecord record, Instant timestamp) {
        var existing = failureRepository.findByTenantIdAndTransactionId(record.getTenantId(), record.getId());
        if (existing.isPresent()) {
            // G2.5: a replayed leg that fails again reopens its (resolved) failure row instead of adding a second one.
            if (existing.get().isResolved()) {
                existing.get().setResolved(false);
                failureRepository.save(existing.get());
            }
            return;
        }
        Map<String, Object> ctx = new LinkedHashMap<>();
        ctx.put("transactionId", record.getId());
        ctx.put("orderId", record.getOrderId());
        ctx.put("type", record.getType());
        ctx.put("amount", record.getAmount());
        ctx.put("currency", record.getCurrency());
        ctx.put("eventTimestamp", timestamp);
        String payload;
        try {
            payload = JSON.writeValueAsString(ctx);
        } catch (Exception e) {
            payload = ctx.toString();
        }
        failureRepository.save(ReconciliationFailure.builder()
                .id(UUID.randomUUID())
                .tenantId(record.getTenantId())
                .orderId(record.getOrderId())
                .transactionId(record.getId())
                .failureReason(FAILURE_REASON)
                .rawPayloadContext(payload)
                .resolved(false)
                .createdAt(Instant.now())
                .build());
    }
}
