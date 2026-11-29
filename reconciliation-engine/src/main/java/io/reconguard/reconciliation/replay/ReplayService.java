package io.reconguard.reconciliation.replay;

import io.reconguard.common.logging.TransactionMdc;
import io.reconguard.common.model.MonetaryAmount;
import io.reconguard.common.model.TransactionEvent;
import io.reconguard.common.model.TransactionEventType;
import io.reconguard.reconciliation.domain.PendingLeg;
import io.reconguard.reconciliation.domain.TransactionRecord;
import io.reconguard.reconciliation.repository.PendingLegRepository;
import io.reconguard.reconciliation.repository.ReconciliationFailureRepository;
import io.reconguard.reconciliation.repository.TransactionRepository;
import io.reconguard.reconciliation.service.LegSlaResolver;
import io.reconguard.reconciliation.tenant.config.TenantConfig;
import io.reconguard.reconciliation.tenant.config.TenantConfigService;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * G2.5: re-publishes the stored legs of one tenant and event-time range to the raw topic so the matching engine
 * evaluates them again (after a config change, a late counterpart import, or an incident).
 * <ol>
 *   <li>Select legs in the range with the requested statuses (default UNRESOLVED and FAILED; MATCHED legs only when
 *       {@code includeMatched}, which is a safe no-op because of step 4).</li>
 *   <li>In one DB transaction: FAILED legs are reopened as UNRESOLVED with a fresh SLA window, get their
 *       {@code pending_legs} row back, and their old failure row and AI suggestion are closed.</li>
 *   <li>After commit each leg is published with message id {@code replay:<replayId>:<transactionId>}, key
 *       {@code tenant:correlationKey} (so legs of one order stay ordered).</li>
 *   <li>The engine inbox (G1.4) drops a message id it has seen and a leg already in a terminal state is never reset, so
 *       replaying the same {@code replayId} twice, or replaying matched legs, changes nothing.</li>
 * </ol>
 * A failed publish leaves the leg UNRESOLVED; call again with the same {@code replayId} to finish the rest. The sweeper
 * fails the leg again if it never matches.
 */
@Slf4j
@Service
public class ReplayService {

    public static final int MAX_LEGS_PER_REPLAY = 5000;
    private static final Set<String> DEFAULT_STATUSES = Set.of("UNRESOLVED", "FAILED");
    private static final Set<String> ALL_STATUSES = Set.of("UNRESOLVED", "FAILED", "MATCHED", "LATE_MATCHED");

    public record ReplayResult(String replayId, int selected, int reopened, int published) {
    }

    private final TransactionRepository transactions;
    private final PendingLegRepository pendingLegs;
    private final ReconciliationFailureRepository failures;
    private final LegSlaResolver slaResolver;
    private final TenantConfigService tenantConfigs;
    private final KafkaTemplate<String, Object> kafka;
    private final TransactionTemplate tx;
    private final String rawTopic;

    public ReplayService(TransactionRepository transactions, PendingLegRepository pendingLegs,
                         ReconciliationFailureRepository failures, LegSlaResolver slaResolver,
                         TenantConfigService tenantConfigs, KafkaTemplate<String, Object> kafka,
                         PlatformTransactionManager transactionManager,
                         @Value("${reconguard.topics.raw-transactions}") String rawTopic) {
        this.transactions = transactions;
        this.pendingLegs = pendingLegs;
        this.failures = failures;
        this.slaResolver = slaResolver;
        this.tenantConfigs = tenantConfigs;
        this.kafka = kafka;
        this.tx = new TransactionTemplate(transactionManager);
        this.rawTopic = rawTopic;
    }

    public ReplayResult replay(String tenantId, Instant from, Instant to, boolean includeMatched, String replayId) {
        if (from == null || to == null || !from.isBefore(to)) {
            throw new IllegalArgumentException("from and to are required and from must be before to");
        }
        String id = replayId == null || replayId.isBlank() ? UUID.randomUUID().toString() : replayId.strip();
        if (id.length() > 64) {
            throw new IllegalArgumentException("replayId must be at most 64 characters");
        }

        List<TransactionEvent> toPublish = new ArrayList<>();
        int[] counts = new int[2]; // selected, reopened
        tx.executeWithoutResult(status -> {
            List<TransactionRecord> legs = transactions.findForReplay(tenantId, from, to,
                    includeMatched ? ALL_STATUSES : DEFAULT_STATUSES, PageRequest.ofSize(MAX_LEGS_PER_REPLAY + 1));
            if (legs.size() > MAX_LEGS_PER_REPLAY) {
                throw new IllegalArgumentException("Range holds more than " + MAX_LEGS_PER_REPLAY
                        + " legs; narrow it and replay in slices");
            }
            counts[0] = legs.size();
            TenantConfig cfg = tenantConfigs.get(tenantId);
            for (TransactionRecord leg : legs) {
                if ("FAILED".equals(leg.getStatus())) {
                    Instant expiresAt = Instant.now().plus(slaResolver.slaFor(tenantId, leg.getGateway(), cfg));
                    if (transactions.reopenFailed(leg.getId(), tenantId, expiresAt, Instant.now()) == 1) {
                        pendingLegs.save(PendingLeg.builder()
                                .transactionId(leg.getId()).tenantId(tenantId)
                                .correlationKey(leg.getCorrelationKey() != null ? leg.getCorrelationKey() : leg.getOrderId())
                                .legType(leg.getType()).amount(leg.getAmount()).currency(leg.getCurrency())
                                .eventTimestamp(leg.getEventTimestamp()).expiresAt(expiresAt).build());
                        failures.markResolved(tenantId, leg.getId());
                        failures.obsoleteSuggestion(tenantId, leg.getId());
                        counts[1]++;
                    } else {
                        continue; // changed state meanwhile; do not replay
                    }
                }
                toPublish.add(toEvent(leg, id));
            }
        });

        int published = 0;
        for (TransactionEvent event : toPublish) {
            try {
                ProducerRecord<String, Object> record = new ProducerRecord<>(rawTopic, null,
                        tenantId + ":" + event.effectiveCorrelationKey(), event);
                record.headers().add(TransactionMdc.TENANT_HEADER, tenantId.getBytes(StandardCharsets.UTF_8));
                record.headers().add(TransactionMdc.CORRELATION_HEADER, ("replay-" + id).getBytes(StandardCharsets.UTF_8));
                kafka.send(record).get(20, TimeUnit.SECONDS);
                published++;
            } catch (Exception e) {
                if (e instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
                log.error("Replay {} stopped after {} of {} legs; repeat with the same replayId to continue",
                        id, published, toPublish.size(), e);
                throw new IllegalStateException("Replay " + id + " published " + published + " of " + toPublish.size()
                        + " legs before a Kafka error; repeat with the same replayId", e);
            }
        }
        log.info("Replay {} done. Tenant: {}, selected: {}, reopened: {}, published: {}", id, tenantId, counts[0], counts[1], published);
        return new ReplayResult(id, counts[0], counts[1], published);
    }

    private static TransactionEvent toEvent(TransactionRecord leg, String replayId) {
        return new TransactionEvent(leg.getId(), leg.getTenantId(), leg.getOrderId(),
                new MonetaryAmount(leg.getAmount(), leg.getCurrency()), TransactionEventType.valueOf(leg.getType()),
                leg.getEventTimestamp(), leg.getGateway(), null, null,
                "replay:" + replayId + ":" + leg.getId(), leg.getCorrelationKey());
    }
}
