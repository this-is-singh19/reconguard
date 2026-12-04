package io.reconguard.reconciliation.service;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.reconguard.common.model.TransactionEvent;
import io.reconguard.common.model.TransactionEventType;
import io.reconguard.common.model.Money;
import io.reconguard.reconciliation.tenant.config.TenantConfig;
import io.reconguard.reconciliation.tenant.config.TenantConfigService;
import io.reconguard.reconciliation.domain.InboxMessage;
import io.reconguard.reconciliation.domain.MatchGroup;
import io.reconguard.reconciliation.domain.PendingLeg;
import io.reconguard.reconciliation.domain.TransactionRecord;
import io.reconguard.reconciliation.metrics.ReconMetrics;
import io.reconguard.reconciliation.repository.InboxMessageRepository;
import io.reconguard.reconciliation.repository.MatchGroupRepository;
import io.reconguard.reconciliation.repository.PendingLegRepository;
import io.reconguard.reconciliation.repository.ReconciliationFailureRepository;
import io.reconguard.reconciliation.repository.TransactionRepository;
import io.reconguard.reconciliation.window.WindowBufferService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Matching of one incoming leg. Flow (all inside one DB transaction):
 * <ol>
 *   <li>G1.4 inbox: a message id already seen, or a leg already in a terminal state, is dropped.</li>
 *   <li>1:1 match against a pending counterpart (Redis cache first, then {@code pending_legs}, G1.3).</li>
 *   <li>G1.6 N:1 (several pending legs sum to the incoming leg) and 1:N (incoming leg is a partial against a larger
 *       pending anchor) via {@code match_groups}. SETTLEMENT / FEE / REFUND / CHARGEBACK attach to a MATCHED payment.</li>
 *   <li>G1.2 late match: a FAILED counterpart is reopened and both legs become LATE_MATCHED.</li>
 *   <li>Otherwise the leg stays UNRESOLVED (pending) until its gateway SLA expires.</li>
 * </ol>
 * Matching is always scoped to the event's tenant (A3.12) and correlation key (G1.1, defaults to orderId).
 */
@Slf4j
@Service
public class MatchingEngineService {

    private final TransactionRepository transactionRepository;
    private final PendingLegRepository pendingLegRepository;
    private final MatchGroupRepository matchGroupRepository;
    private final ReconciliationFailureRepository failureRepository;
    private final InboxMessageRepository inboxRepository;
    private final WindowBufferService windowBufferService;
    private final TenantConfigService tenantConfigs;
    private final LegSlaResolver slaResolver;
    private final MeterRegistry meterRegistry;
    private final ReconMetrics reconMetrics;

    /** G4.5: optional, observe-only anomaly guard. */
    private io.reconguard.reconciliation.anomaly.AnomalyDetectionService anomalyGuard;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setAnomalyGuard(io.reconguard.reconciliation.anomaly.AnomalyDetectionService anomalyGuard) {
        this.anomalyGuard = anomalyGuard;
    }

    private final Counter matchedCounter;
    private final Counter unresolvedCounter;
    private final Counter lateMatchedCounter;
    private final Counter groupMatchedCounter;
    private final Counter duplicateCounter;
    private final Counter skippedGatewayCounter;

    public static final String STATUS_MATCHED = "MATCHED";
    public static final String STATUS_LATE_MATCHED = "LATE_MATCHED";
    public static final String STATUS_UNRESOLVED = "UNRESOLVED";
    public static final String STATUS_FAILED = "FAILED";
    private static final String STATUS_DUPLICATE = "DUPLICATE";
    private static final String STATUS_SKIPPED = "SKIPPED";

    public MatchingEngineService(TransactionRepository transactionRepository,
                                 PendingLegRepository pendingLegRepository,
                                 MatchGroupRepository matchGroupRepository,
                                 ReconciliationFailureRepository failureRepository,
                                 InboxMessageRepository inboxRepository,
                                 WindowBufferService windowBufferService,
                                 TenantConfigService tenantConfigs,
                                 LegSlaResolver slaResolver,
                                 MeterRegistry meterRegistry,
                                 ReconMetrics reconMetrics) {
        this.transactionRepository = transactionRepository;
        this.pendingLegRepository = pendingLegRepository;
        this.matchGroupRepository = matchGroupRepository;
        this.failureRepository = failureRepository;
        this.inboxRepository = inboxRepository;
        this.windowBufferService = windowBufferService;
        this.tenantConfigs = tenantConfigs;
        this.slaResolver = slaResolver;
        this.meterRegistry = meterRegistry;
        this.reconMetrics = reconMetrics;

        this.matchedCounter = outcome("matched", "Number of successfully matched transaction pairs");
        this.unresolvedCounter = outcome("unresolved", "Number of unmatched buffered transactions");
        this.lateMatchedCounter = outcome("late_matched", "Number of FAILED legs closed by a late counterpart");
        this.groupMatchedCounter = outcome("group_matched", "Number of legs matched through a 1:N / N:1 group");
        this.duplicateCounter = outcome("duplicate", "Number of redelivered messages dropped by the inbox");
        this.skippedGatewayCounter = outcome("skipped_gateway", "Number of legs dropped because the tenant disabled their gateway");
    }

    private Counter outcome(String name, String description) {
        return Counter.builder("reconguard.recon.matching.outcomes")
                .tag("outcome", name).description(description).register(meterRegistry);
    }

    /** Executes reconciliation matching for one incoming leg. */
    @Transactional
    public void reconcile(TransactionEvent event) {
        Timer.Sample sample = Timer.start(meterRegistry);
        String status = STATUS_UNRESOLVED;
        try {
            status = processReconciliation(event);
            if (STATUS_MATCHED.equals(status) || STATUS_LATE_MATCHED.equals(status)) {
                io.reconguard.reconciliation.anomaly.AnomalyObserver.outcome(anomalyGuard, event.tenantId(), true);
            }
        } finally {
            sample.stop(
                Timer.builder("reconguard.recon.match.latency")
                        .description("Latency of the reconciliation window matching engine execution")
                        .tag("tenant", event.tenantId())
                        .tag("status", status)
                        .publishPercentiles(0.50, 0.95, 0.99)
                        // G5.5: explicit 1s bucket so the "99% reconciled < 1s" SLO is a plain ratio
                        .serviceLevelObjectives(Duration.ofSeconds(1))
                        .register(meterRegistry)
            );
        }
    }

    private String processReconciliation(TransactionEvent event) {
        log.info("Executing matching evaluation algorithm for TxId: {}, OrderId: {}",
                event.transactionId(), event.orderId());

        String tenant = event.tenantId();
        String key = event.effectiveCorrelationKey();

        // G2.3: per-tenant rules (tolerance, time window, SLA, enabled gateways) replace the global defaults.
        TenantConfig cfg = tenantConfigs.get(tenant);
        if (!cfg.isGatewayEnabled(event.gateway())) {
            log.warn("Leg dropped: gateway {} is not enabled for tenant {}. TxId: {}", event.gateway(), tenant, event.transactionId());
            skippedGatewayCounter.increment();
            return STATUS_SKIPPED;
        }

        // G1.4: the DB is the authority on "seen before"; the Redis claim in the consumer is only a fast path.
        if (inboxRepository.existsById(new InboxMessage.Key(tenant, event.effectiveMessageId()))) {
            return duplicate(event, "message already processed");
        }
        var existing = transactionRepository.findById(event.transactionId());
        if (existing.isPresent() && tenant.equals(existing.get().getTenantId())
                && !STATUS_UNRESOLVED.equals(existing.get().getStatus())) {
            // A redelivered leg must never reset a MATCHED / FAILED row back to UNRESOLVED.
            return duplicate(event, "leg already " + existing.get().getStatus());
        }
        inboxRepository.save(new InboxMessage(tenant, event.effectiveMessageId(), Instant.now()));

        if (LegRules.isCore(event.type())) {
            String result = matchCoreLeg(event, tenant, key, cfg);
            if (result != null) {
                return result;
            }
        } else {
            if (attachToMatchedPayment(event, tenant, key, cfg)) {
                groupMatchedCounter.increment();
                return STATUS_MATCHED;
            }
        }

        // No counterpart: keep the leg durable (transactions + pending_legs) and cache it for the window.
        log.info("No matching counterpart found within tolerance parameters. Saving leg and buffering key: {}", key);
        Instant expiresAt = Instant.now().plus(slaResolver.slaFor(tenant, event.gateway(), cfg));
        upsertLeg(event, STATUS_UNRESOLVED, null, null, expiresAt);
        pendingLegRepository.save(PendingLeg.builder()
                .transactionId(event.transactionId())
                .tenantId(tenant)
                .correlationKey(key)
                .legType(event.type().name())
                .amount(event.monetaryAmount().value())
                .currency(event.monetaryAmount().currency())
                .eventTimestamp(event.timestamp())
                .expiresAt(expiresAt)
                .build());
        windowBufferService.bufferEvent(event);
        unresolvedCounter.increment();
        return STATUS_UNRESOLVED;
    }

    private String duplicate(TransactionEvent event, String reason) {
        log.warn("Duplicate leg dropped ({}). Tenant: {}, TxId: {}, MessageId: {}",
                reason, event.tenantId(), event.transactionId(), event.effectiveMessageId());
        reconMetrics.idempotencyDuplicate(event.tenantId());
        duplicateCounter.increment();
        return STATUS_DUPLICATE;
    }

    /** ORDER / PAYMENT legs. Returns the resulting status, or null when the leg has to stay pending. */
    private String matchCoreLeg(TransactionEvent event, String tenant, String key, TenantConfig cfg) {
        TransactionEventType side = LegRules.opposite(event.type());

        // 1. Fast path: Redis cache. The pending_legs delete is the actual claim, so a stale cache entry is harmless.
        TransactionEvent buffered = windowBufferService.getBufferedCounterparty(tenant, key, side);
        reconMetrics.windowBufferLookup(tenant, buffered != null);
        if (buffered != null && fits(event, buffered.type().name(), buffered.monetaryAmount().currency(),
                buffered.monetaryAmount().value(), buffered.timestamp(), cfg)
                && pendingLegRepository.claim(buffered.transactionId(), tenant) == 1) {
            return completePair(event, buffered.transactionId(), buffered.timestamp(), side, key);
        }

        // 2. Source of truth: pending legs of the opposite side, locked with SKIP LOCKED.
        List<PendingLeg> pending = pendingLegRepository.lockCounterparts(tenant, key, List.of(side.name()));
        for (PendingLeg candidate : pending) {
            if (fits(event, candidate.getLegType(), candidate.getCurrency(), candidate.getAmount(), candidate.getEventTimestamp(), cfg)
                    && pendingLegRepository.claim(candidate.getTransactionId(), tenant) == 1) {
                return completePair(event, candidate.getTransactionId(), candidate.getEventTimestamp(), side, key);
            }
        }

        // 3. G1.6 N:1: several pending legs together equal the incoming leg.
        List<PendingLeg> sameCurrencyInWindow = pending.stream()
                .filter(p -> p.getCurrency().equalsIgnoreCase(event.monetaryAmount().currency())
                        && withinTime(event.timestamp(), p.getEventTimestamp(), cfg))
                .toList();
        if (sameCurrencyInWindow.size() >= 2) {
            BigDecimal sum = sameCurrencyInWindow.stream().map(PendingLeg::getAmount)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            if (withinAmount(event.monetaryAmount().value(), sum, event.monetaryAmount().currency(), cfg)) {
                return completeManyToOne(event, sameCurrencyInWindow, sum, tenant, key, side);
            }
        }

        // 4. G1.6 1:N: the incoming leg is a partial against a larger pending anchor.
        for (PendingLeg anchor : sameCurrencyInWindow) {
            if (anchor.getAmount().subtract(event.monetaryAmount().value()).compareTo(cfg.amountTolerance()) > 0
                    && attach(event, anchor.getTransactionId(), anchor.getAmount(), anchor.getCurrency(), true, tenant, key, cfg)) {
                groupMatchedCounter.increment();
                return STATUS_MATCHED;
            }
        }

        // 5. G1.2 late match: the counterpart already failed; reopen and close both.
        List<TransactionRecord> failed = transactionRepository.findFailedByCorrelation(tenant, key, List.of(side.name()));
        for (TransactionRecord late : failed) {
            if (fits(event, late.getType(), late.getCurrency(), late.getAmount(), late.getEventTimestamp(), cfg)) {
                return completeLateMatch(event, late, tenant);
            }
        }
        return null;
    }

    private String completePair(TransactionEvent event, String counterpartId, Instant counterpartTs,
                                TransactionEventType side, String key) {
        upsertLeg(event, STATUS_MATCHED, counterpartId, null, null);
        int linked = transactionRepository.linkAndMatch(counterpartId, event.transactionId(), event.tenantId(), Instant.now());
        if (linked != 1) {
            // Counterpart changed state between read and update (e.g. swept to FAILED). Roll back this tx.
            throw new IllegalStateException("Counterpart " + counterpartId + " changed state during match");
        }
        windowBufferService.removeEvent(event.tenantId(), key, side);
        matchedCounter.increment();
        recordLegAge(event, counterpartTs);
        log.info("Reconciliation matched legs. Current TxId: {}, Counterparty TxId: {}", event.transactionId(), counterpartId);
        return STATUS_MATCHED;
    }

    private String completeManyToOne(TransactionEvent event, List<PendingLeg> legs, BigDecimal sum,
                                     String tenant, String key, TransactionEventType side) {
        Instant now = Instant.now();
        MatchGroup group = newGroup(tenant, key, event.transactionId(), event.monetaryAmount().currency(),
                event.monetaryAmount().value());
        group.setAttachedAmount(sum);
        group.setResidualAmount(event.monetaryAmount().value().subtract(sum));
        group.setStatus(MatchGroup.CLOSED);
        matchGroupRepository.save(group);

        upsertLeg(event, STATUS_MATCHED, legs.get(0).getTransactionId(), group.getId(), null);
        for (PendingLeg leg : legs) {
            if (pendingLegRepository.claim(leg.getTransactionId(), tenant) != 1
                    || transactionRepository.linkToGroup(leg.getTransactionId(), event.transactionId(),
                    group.getId(), tenant, now) != 1) {
                throw new IllegalStateException("Pending leg " + leg.getTransactionId() + " changed state during group match");
            }
            recordLegAge(event, leg.getEventTimestamp());
        }
        windowBufferService.removeEvent(tenant, key, side);
        groupMatchedCounter.increment();
        log.info("Reconciliation matched {} legs into group {} for TxId: {}", legs.size(), group.getId(), event.transactionId());
        return STATUS_MATCHED;
    }

    /**
     * Attaches {@code event} to the group of an anchor leg if it fits the remaining residual. Closes the group (and
     * matches a pending anchor) when the residual falls within tolerance.
     */
    private boolean attach(TransactionEvent event, String anchorId, BigDecimal anchorAmount, String currency,
                           boolean anchorPending, String tenant, String key, TenantConfig cfg) {
        MatchGroup group = matchGroupRepository.findByTenantIdAndAnchorTransactionId(tenant, anchorId)
                .orElseGet(() -> newGroup(tenant, key, anchorId, currency, anchorAmount));
        BigDecimal amount = event.monetaryAmount().value();
        if (group.isClosed() || amount.subtract(group.getResidualAmount()).compareTo(cfg.amountTolerance()) > 0) {
            return false;
        }
        group.setAttachedAmount(group.getAttachedAmount().add(amount));
        group.setResidualAmount(group.getAnchorAmount().subtract(group.getAttachedAmount()));
        group.setUpdatedAt(Instant.now());
        boolean closes = group.getResidualAmount().abs().compareTo(cfg.amountTolerance()) <= 0;
        if (closes) {
            group.setStatus(MatchGroup.CLOSED);
        }
        matchGroupRepository.save(group);

        upsertLeg(event, STATUS_MATCHED, anchorId, group.getId(), null);
        if (closes && anchorPending) {
            if (pendingLegRepository.claim(anchorId, tenant) != 1
                    || transactionRepository.linkToGroup(anchorId, event.transactionId(), group.getId(), tenant, Instant.now()) != 1) {
                throw new IllegalStateException("Anchor " + anchorId + " changed state during group match");
            }
            windowBufferService.removeEvent(tenant, key, LegRules.opposite(event.type()));
        }
        log.info("Leg {} attached to group {} (anchor {}), residual {}, {}", event.transactionId(), group.getId(),
                anchorId, group.getResidualAmount(), group.getStatus());
        return true;
    }

    /** SETTLEMENT / FEE / REFUND / CHARGEBACK attach to a MATCHED payment of the same correlation key and currency. */
    private boolean attachToMatchedPayment(TransactionEvent event, String tenant, String key, TenantConfig cfg) {
        List<TransactionRecord> anchors = transactionRepository.findAnchors(
                tenant, key, List.of(TransactionEventType.PAYMENT.name()), List.of(STATUS_MATCHED));
        for (TransactionRecord anchor : anchors) {
            if (anchor.getCurrency().equalsIgnoreCase(event.monetaryAmount().currency())
                    && attach(event, anchor.getId(), anchor.getAmount(), anchor.getCurrency(), false, tenant, key, cfg)) {
                return true;
            }
        }
        return false;
    }

    /** G1.2: a FAILED leg gets its counterpart after all. Both legs become LATE_MATCHED, the failure and its AI suggestion are closed. */
    private String completeLateMatch(TransactionEvent event, TransactionRecord late, String tenant) {
        upsertLeg(event, STATUS_LATE_MATCHED, late.getId(), null, null);
        if (transactionRepository.linkLateMatch(late.getId(), event.transactionId(), tenant, Instant.now()) != 1) {
            throw new IllegalStateException("Failed leg " + late.getId() + " changed state during late match");
        }
        failureRepository.markResolved(tenant, late.getId());
        failureRepository.obsoleteSuggestion(tenant, late.getId());
        lateMatchedCounter.increment();
        recordLegAge(event, late.getEventTimestamp());
        log.info("Late match: TxId {} closed previously FAILED leg {}", event.transactionId(), late.getId());
        return STATUS_LATE_MATCHED;
    }

    private MatchGroup newGroup(String tenant, String key, String anchorId, String currency, BigDecimal anchorAmount) {
        return MatchGroup.builder()
                .id(UUID.randomUUID())
                .tenantId(tenant)
                .correlationKey(key)
                .anchorTransactionId(anchorId)
                .currency(currency)
                .anchorAmount(anchorAmount)
                .attachedAmount(BigDecimal.ZERO)
                .residualAmount(anchorAmount)
                .status(MatchGroup.OPEN)
                .createdAt(Instant.now())
                .build();
    }

    private void recordLegAge(TransactionEvent event, Instant counterpartTimestamp) {
        if (event.timestamp() != null && counterpartTimestamp != null) {
            reconMetrics.legAgeAtMatch(event.tenantId(),
                    Duration.between(counterpartTimestamp, event.timestamp()).abs());
        }
    }

    private boolean fits(TransactionEvent event, String counterpartType, String counterpartCurrency,
                         BigDecimal counterpartAmount, Instant counterpartTimestamp, TenantConfig cfg) {
        return !event.type().name().equalsIgnoreCase(counterpartType)
                && event.monetaryAmount().currency().equalsIgnoreCase(counterpartCurrency)
                && withinAmount(event.monetaryAmount().value(), counterpartAmount, event.monetaryAmount().currency(), cfg)
                && withinTime(event.timestamp(), counterpartTimestamp, cfg);
    }

    /**
     * G2.2: amounts are compared at the currency's minor-unit precision (JPY whole yen, KWD three decimals), so a
     * tolerance below one minor unit means "exact" for that currency. Unknown currencies fall back to raw values.
     */
    private boolean withinAmount(BigDecimal a, BigDecimal b, String currency, TenantConfig cfg) {
        return minor(a, currency).subtract(minor(b, currency)).abs().compareTo(cfg.amountTolerance()) <= 0;
    }

    private static BigDecimal minor(BigDecimal value, String currency) {
        try {
            return Money.ofRounded(value, currency, java.math.RoundingMode.HALF_EVEN).amount();
        } catch (IllegalArgumentException e) {
            return value;
        }
    }

    private boolean withinTime(Instant a, Instant b, TenantConfig cfg) {
        return Duration.between(a, b).abs().compareTo(cfg.matchTimeWindow()) <= 0;
    }

    /**
     * Inserts or updates one leg by transaction id. A row owned by another tenant is never touched (A3.12):
     * transaction ids are global primary keys, so a collision across tenants is rejected, not overwritten.
     */
    private void upsertLeg(TransactionEvent event, String status, String counterpartId, UUID groupId, Instant expiresAt) {
        var existing = transactionRepository.findById(event.transactionId());
        if (existing.isPresent() && !event.tenantId().equals(existing.get().getTenantId())) {
            throw new IllegalArgumentException(
                    "Transaction id " + event.transactionId() + " already belongs to another tenant");
        }

        TransactionRecord record = existing.orElseGet(TransactionRecord::new);
        record.setId(event.transactionId());
        record.setTenantId(event.tenantId());
        record.setOrderId(event.orderId());
        record.setCorrelationKey(event.effectiveCorrelationKey());
        record.setGateway(event.gateway());
        record.setAmount(event.monetaryAmount().value());
        record.setCurrency(event.monetaryAmount().currency());
        record.setType(event.type().name());
        record.setStatus(status);
        record.setEventTimestamp(event.timestamp());
        record.setMatchedWithTransactionId(counterpartId);
        record.setMatchGroupId(groupId);
        record.setExpiresAt(expiresAt);
        transactionRepository.save(record);
    }
}
