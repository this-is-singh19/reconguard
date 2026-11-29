package io.reconguard.reconciliation.window;

import io.reconguard.common.model.TransactionEvent;
import io.reconguard.reconciliation.config.WindowProperties;
import io.reconguard.common.model.TransactionEventType;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;
import java.time.Duration;

/**
 * G1.3: read cache only. The source of truth for pending legs is the {@code pending_legs} table; losing this buffer
 * (TTL, restart, flush) never loses a leg. Keys use the correlation key (defaults to orderId, G1.1).
 * <p>
 * Short-lived buffer of unmatched legs (A3.5 cardinality rule: at most one buffered leg per order per side).
 * Each side has its own slot, so an ORDER waiting for a PAYMENT is not overwritten by a non-matching PAYMENT.
 * Same-side duplicates still overwrite their own slot; the DB keeps every leg, and the sweeper fails the rest.
 */
@Service
public class WindowBufferService {

    private final RedisTemplate<String, Object> redisTemplate;
    private static final String BUFFER_PREFIX = "reconguard:window:buffer:";
    private final Duration bufferTtl;

    public WindowBufferService(RedisTemplate<String, Object> redisTemplate, WindowProperties windowProperties) {
        this.redisTemplate = redisTemplate;
        this.bufferTtl = windowProperties.bufferTtl();
    }

    /**
     * Stashes an unmatched transaction leg into the temporary configurable window buffer (reconguard.window.buffer-ttl).
     */
    public void bufferEvent(TransactionEvent event) {
        redisTemplate.opsForValue().set(key(event.tenantId(), event.effectiveCorrelationKey(), event.type()),
                event, bufferTtl);
    }

    /**
     * Returns the buffered leg of the given side (the counterparty of the incoming event), or null.
     */
    public TransactionEvent getBufferedCounterparty(String tenantId, String correlationKey, TransactionEventType counterpartyType) {
        Object cached = redisTemplate.opsForValue().get(key(tenantId, correlationKey, counterpartyType));
        return cached instanceof TransactionEvent event ? event : null;
    }

    /**
     * Removes the buffered leg of the given side once a match has been finalized.
     */
    public void removeEvent(String tenantId, String correlationKey, TransactionEventType side) {
        redisTemplate.delete(key(tenantId, correlationKey, side));
    }

    private static String key(String tenantId, String correlationKey, TransactionEventType side) {
        return BUFFER_PREFIX + tenantId + ":" + correlationKey + ":" + side.name();
    }
}
