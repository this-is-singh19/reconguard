package io.reconguard.ingestion.controller;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import io.reconguard.common.model.TransactionEvent;
import io.reconguard.common.multitenancy.TenantContext;
import io.reconguard.ingestion.dto.GenericGatewayPayload;
import io.reconguard.ingestion.dto.StripeWebhookPayload;
import io.reconguard.ingestion.producer.TransactionProducer;
import io.reconguard.ingestion.service.NormalizationService;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.function.Supplier;

@Slf4j
@RestController
@RequestMapping("/api/v1/webhooks")
public class WebhookController {

    private final NormalizationService normalizationService;
    private final TransactionProducer transactionProducer;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final MeterRegistry meterRegistry;

    private static final String IDEMPOTENCY_KEY_PREFIX = "recon:ingest:idempotency:";
    private static final Duration IDEMPOTENCY_TTL = Duration.ofHours(24);
    /** Placeholder stored while the first request is still being processed. */
    private static final String IN_PROGRESS = "IN_PROGRESS";

    // Clean constructor injection (Spring automatically wires these, no @Autowired needed)
    public WebhookController(NormalizationService normalizationService,
                             TransactionProducer transactionProducer,
                             StringRedisTemplate redisTemplate,
                             ObjectMapper objectMapper,
                             MeterRegistry meterRegistry) {
        this.meterRegistry = meterRegistry;
        this.normalizationService = normalizationService;
        this.transactionProducer = transactionProducer;
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    /**
     * Accepts incoming financial transactions from external payment providers.
     * Uses @Valid to catch structural errors at the front gate.
     * A duplicate X-Idempotency-Key replays the original response body.
     */
    @PostMapping(value = "/transactions", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> ingestTransaction(
            @RequestHeader("X-Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody TransactionEvent event) {
        return accept(idempotencyKey, event.transactionId(), () -> normalizationService.normalize(event));
    }

    /** Stripe webhook (amount in minor units). Idempotency key defaults to the Stripe event id. */
    @PostMapping(value = "/stripe", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> ingestStripe(
            @RequestHeader(value = "X-Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody StripeWebhookPayload payload) {
        if (payload.getGatewayTransactionId() == null || payload.getGatewayTransactionId().isBlank()
                || payload.data() == null || payload.data().object() == null
                || payload.data().object().amountInCents() == null
                || payload.data().object().currency() == null) {
            throw new IllegalArgumentException("Stripe payload must contain data.object id, amount and currency");
        }
        String key = idempotencyKey != null && !idempotencyKey.isBlank() ? idempotencyKey : payload.id();
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("X-Idempotency-Key header or Stripe event id is required");
        }
        payload.getAmountInBaseUnit(); // fail fast (400) on an unknown currency, before claiming the key
        return accept(key, payload.getGatewayTransactionId(), () -> normalizationService.normalize(payload));
    }

    /** Provider-neutral gateway payload (amount in minor units). */
    @PostMapping(value = "/gateway", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> ingestGeneric(
            @RequestHeader("X-Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody GenericGatewayPayload payload) {
        payload.getAmountInBaseUnit(); // fail fast (400) on an unknown currency, before claiming the key
        return accept(idempotencyKey, payload.transactionId(), () -> normalizationService.normalize(payload));
    }

    private ResponseEntity<Map<String, Object>> accept(String idempotencyKey, String rawTransactionId,
                                                       Supplier<TransactionEvent> normalizer) {
        String tenantId = TenantContext.getTenantId();
        String redisKey = IDEMPOTENCY_KEY_PREFIX + tenantId + ":" + idempotencyKey;

        // Atomic check-and-set via Redis SETNX
        Boolean isNewRequest = redisTemplate.opsForValue().setIfAbsent(redisKey, IN_PROGRESS, IDEMPOTENCY_TTL);

        if (Boolean.FALSE.equals(isNewRequest)) {
            meterRegistry.counter("reconguard.ingest.idempotency.duplicates",
                    "tenant", tenantId != null ? tenantId : "unknown").increment();
            log.info("Duplicate ingestion request detected. Key: {}, Tenant: {}", idempotencyKey, tenantId);
            return duplicateResponse(redisKey, idempotencyKey);
        }

        meterRegistry.counter("reconguard.ingest.idempotency.new",
                "tenant", tenantId != null ? tenantId : "unknown").increment();
        log.info("Received fresh transaction ingestion request: ID={}, IdempotencyKey={}",
                rawTransactionId, idempotencyKey);

        TransactionEvent normalized;
        try {
            // 1. Clean data and bind client tenant variables (rejects a body/header tenant mismatch, A4.2)
            normalized = normalizer.get();
            // G1.4: unique per delivery. Scoped by transactionId so a reused client key after the Redis TTL
            // never makes the engine drop a different transaction.
            normalized = normalized.withMessageId(idempotencyKey + ":" + normalized.transactionId());

            // 2. Publish and wait for the broker ack (A4.4)
            transactionProducer.sendTransactionEvent(normalized);
        } catch (RuntimeException ex) {
            // Nothing was published: release the key so the client can retry with the same key.
            redisTemplate.delete(redisKey);
            throw ex;
        }

        Map<String, Object> body = Map.of(
                "status", "ACCEPTED",
                "transactionId", normalized.transactionId(),
                "idempotencyKey", idempotencyKey,
                "duplicate", false,
                "processedAt", Instant.now().toString()
        );

        // 3. Cache the response so a duplicate request can replay it
        redisTemplate.opsForValue().set(redisKey, toJson(body), IDEMPOTENCY_TTL);

        return ResponseEntity.status(HttpStatus.ACCEPTED).body(body);
    }

    private ResponseEntity<Map<String, Object>> duplicateResponse(String redisKey, String idempotencyKey) {
        String cached = redisTemplate.opsForValue().get(redisKey);
        Map<String, Object> original = parseCached(cached);
        if (original != null) {
            return ResponseEntity.status(HttpStatus.ACCEPTED).body(original);
        }
        // First request has not stored its response yet (still in progress).
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(Map.of(
                "status", "ACCEPTED",
                "idempotencyKey", idempotencyKey,
                "duplicate", true,
                "message", "Transaction ingestion already processed or in progress"
        ));
    }

    private Map<String, Object> parseCached(String cached) {
        if (cached == null || IN_PROGRESS.equals(cached)) {
            return null;
        }
        try {
            return objectMapper.readValue(cached, new TypeReference<Map<String, Object>>() {});
        } catch (JsonProcessingException ex) {
            log.warn("Could not parse cached ingestion response; treating as in progress");
            return null;
        }
    }

    private String toJson(Map<String, Object> body) {
        try {
            return objectMapper.writeValueAsString(body);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize ingestion response", ex);
        }
    }
}
