package io.reconguard.reconciliation.consumer;

import io.reconguard.common.logging.TransactionMdc;
import io.reconguard.common.model.TransactionEvent;
import io.reconguard.common.multitenancy.TenantContext;
import io.reconguard.reconciliation.config.KafkaConsumerConfig;
import io.reconguard.reconciliation.fairness.TenantConcurrencyLimiter;
import io.reconguard.reconciliation.idempotency.IdempotencyGuard;
import io.reconguard.reconciliation.repository.TransactionRepository;
import io.reconguard.reconciliation.service.MatchingEngineService;
import io.reconguard.reconciliation.tenant.TenantProvisioner;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.annotation.RetryableTopic;
import org.springframework.kafka.retrytopic.TopicSuffixingStrategy;
import org.springframework.retry.annotation.Backoff;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Component;

@Slf4j
@Component
public class TransactionConsumer {

    private final MatchingEngineService matchingEngineService;
    private final IdempotencyGuard idempotencyGuard;
    private final TransactionRepository transactionRepository;
    private final TenantProvisioner tenantProvisioner;
    /** G3.6: optional (absent in plain unit tests): per-tenant in-flight cap. */
    private TenantConcurrencyLimiter limiter;

    /** G4.5: optional anomaly guard; observe-only. */
    private io.reconguard.reconciliation.anomaly.AnomalyDetectionService anomalyGuard;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setAnomalyGuard(io.reconguard.reconciliation.anomaly.AnomalyDetectionService anomalyGuard) {
        this.anomalyGuard = anomalyGuard;
    }

    public TransactionConsumer(MatchingEngineService matchingEngineService,
                               IdempotencyGuard idempotencyGuard,
                               TransactionRepository transactionRepository,
                               TenantProvisioner tenantProvisioner) {
        this.matchingEngineService = matchingEngineService;
        this.idempotencyGuard = idempotencyGuard;
        this.transactionRepository = transactionRepository;
        this.tenantProvisioner = tenantProvisioner;
    }

    /**
     * G3.2: non-blocking retries. A failed record is forwarded to {@code <raw>-retry-1000}, then {@code -retry-4000},
     * then {@code -retry-16000}, and finally to {@code <raw>.DLQ} (the existing shared DLQ, read by
     * {@link DeadLetterConsumer}). The partition is never blocked by a back-off sleep. Data errors skip the retries.
     */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setLimiter(TenantConcurrencyLimiter limiter) {
        this.limiter = limiter;
    }

    @RetryableTopic(
            attempts = "4",
            backoff = @Backoff(delay = 1000, multiplier = 4.0, maxDelay = 16000),
            dltTopicSuffix = KafkaConsumerConfig.DLQ_SUFFIX,
            retryTopicSuffix = "-retry",
            topicSuffixingStrategy = TopicSuffixingStrategy.SUFFIX_WITH_DELAY_VALUE,
            numPartitions = "${reconguard.kafka.raw-partitions:12}",
            kafkaTemplate = "kafkaTemplate",
            listenerContainerFactory = KafkaConsumerConfig.TRANSACTION_EVENT_LISTENER_FACTORY,
            exclude = {IllegalArgumentException.class, NullPointerException.class}
    )
    @KafkaListener(
            topics = "${reconguard.topics.raw-transactions}",
            groupId = "${spring.kafka.consumer.group-id}",
            containerFactory = KafkaConsumerConfig.TRANSACTION_EVENT_LISTENER_FACTORY
    )
    public void consumeTransaction(@Payload TransactionEvent event,
                                   @Header(name = TransactionMdc.CORRELATION_HEADER, required = false) String correlationHeader,
                                   @Header(name = TransactionMdc.TRACEPARENT_HEADER, required = false) String traceparentHeader) {
        // MDC ids are removed on scope exit, including when the listener throws.
        try (TransactionMdc ignored = TransactionMdc.open(
                event.tenantId(), event.orderId(), event.transactionId(), correlationHeader, traceparentHeader)) {
            if (limiter == null) {
                process(event);
            } else {
                try (TenantConcurrencyLimiter.Permit ignoredPermit = limiter.acquire(event.tenantId())) {
                    process(event);
                }
            }
        }
    }

    /** Header-less entry point (direct calls, tests). */
    public void consumeTransaction(TransactionEvent event) {
        consumeTransaction(event, null, null);
    }

    private void process(TransactionEvent event) {
        log.info("Received transaction stream event from Kafka. TxId: {}, Type: {}",
                event.transactionId(), event.type());

        // G1.7: bind the tenant before any DB access, including the duplicate check below, so the transaction's
        // row-level-security scope (app.tenant_id) is the event's tenant.
        TenantContext.setTenantId(event.tenantId());
        try {
            processWithTenant(event);
        } finally {
            // ALWAYS clear the context after execution finishes to protect the (virtual) thread
            TenantContext.clear();
            log.debug("TenantContext cleared for consumer thread processing.");
        }
    }

    private void processWithTenant(TransactionEvent event) {

        // 1. Evaluate the Atomic Idempotency Guard first
        if (!idempotencyGuard.checkAndClaim(event.tenantId(), event.transactionId())) {
            // A3.2: the Redis claim is only a fast path. The DB row is the authority. A claim without a row means
            // an earlier attempt crashed after claiming and before persisting, so the leg must be processed again.
            if (transactionRepository.existsByIdAndTenantId(event.transactionId(), event.tenantId())) {
                log.warn("Deduplication Guard Triggered! Duplicate event dropped. Tenant: {}, TxId: {}",
                        event.tenantId(), event.transactionId());
                return; // Clean short-circuit. Kafka offset commits normally.
            }
            log.warn("Idempotency claim exists but no persisted leg found; reprocessing. Tenant: {}, TxId: {}",
                    event.tenantId(), event.transactionId());
        }

        try {
            // PC.2: tenants FK must exist before the first leg of a new tenant is persisted
            tenantProvisioner.ensureTenant(event.tenantId());
            matchingEngineService.reconcile(event);
            if (anomalyGuard != null) {
                try {
                    anomalyGuard.observe(event, java.time.Instant.now());
                } catch (RuntimeException ex) {
                    log.warn("Anomaly guard failed (ignored): {}", ex.toString());
                }
            }
            log.info("Successfully processed transaction record: {}", event.transactionId());

        } catch (RuntimeException e) {
            log.error("Error while processing transaction stream record ID: {}. Evicting claim and rethrowing for retry/DLQ.",
                    event.transactionId(), e);

            // Evict the claim so the retry can run. Then rethrow: the DefaultErrorHandler retries and, after
            // the last attempt, publishes to the DLQ. Swallowing here would commit the offset and lose the event.
            try {
                idempotencyGuard.evictClaim(event.tenantId(), event.transactionId());
                log.debug("Evicted idempotency claim after failure for TxId: {}", event.transactionId());
            } catch (RuntimeException redisEx) {
                log.error("Failed to evict idempotency claim for TxId: {}", event.transactionId(), redisEx);
            }
            throw e;
        }
    }
}
