package io.reconguard.reconciliation.fairness;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * G3.6: caps how many records of one tenant the consumer threads process at the same time, so a noisy tenant cannot
 * occupy every listener thread. When a tenant is at its cap, a record waits up to {@code acquire-timeout}; then it
 * throws {@link TenantThrottledException}, which the retry-topic machinery (G3.2) turns into a delayed retry on
 * another topic, freeing the thread for other tenants. Metric {@code reconguard.recon.tenant.inflight} (tag tenant).
 * Broker client quotas are keyed by client id or user, not by tenant, so they cannot give per-tenant fairness here.
 */
@Slf4j
@Component
public class TenantConcurrencyLimiter {

    public static final String METRIC_INFLIGHT = "reconguard.recon.tenant.inflight";
    public static final String METRIC_THROTTLED = "reconguard.recon.tenant.throttled";

    /** Held while a record is processed; closing releases the slot. */
    public interface Permit extends AutoCloseable {
        @Override
        void close();
    }

    private record Slot(Semaphore semaphore, AtomicInteger inflight) {
    }

    private final int defaultCap;
    private final Duration acquireTimeout;
    private final Map<String, Integer> overrides;
    private final MeterRegistry registry;
    private final ConcurrentHashMap<String, Slot> slots = new ConcurrentHashMap<>();

    public TenantConcurrencyLimiter(MeterRegistry registry,
                                    @Value("${reconguard.fairness.max-inflight-per-tenant:2}") int defaultCap,
                                    @Value("${reconguard.fairness.acquire-timeout:2s}") Duration acquireTimeout,
                                    @Value("#{${reconguard.fairness.tenant-overrides:{:}}}") Map<String, Integer> overrides) {
        this.registry = registry;
        this.defaultCap = Math.max(1, defaultCap);
        this.acquireTimeout = acquireTimeout;
        this.overrides = overrides != null ? overrides : Map.of();
    }

    public Permit acquire(String tenantId) {
        String tenant = tenantId != null ? tenantId : "unknown";
        Slot slot = slots.computeIfAbsent(tenant, this::newSlot);
        try {
            if (!slot.semaphore().tryAcquire(acquireTimeout.toMillis(), TimeUnit.MILLISECONDS)) {
                registry.counter(METRIC_THROTTLED, "tenant", tenant).increment();
                throw new TenantThrottledException(tenant);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new TenantThrottledException(tenant);
        }
        slot.inflight().incrementAndGet();
        return () -> {
            slot.inflight().decrementAndGet();
            slot.semaphore().release();
        };
    }

    public int inflight(String tenantId) {
        Slot slot = slots.get(tenantId);
        return slot == null ? 0 : slot.inflight().get();
    }

    private Slot newSlot(String tenant) {
        int cap = Math.max(1, overrides.getOrDefault(tenant, defaultCap));
        Slot slot = new Slot(new Semaphore(cap, true), new AtomicInteger());
        Gauge.builder(METRIC_INFLIGHT, slot.inflight(), AtomicInteger::get)
                .description("Records of this tenant being processed right now")
                .tag("tenant", tenant)
                .register(registry);
        return slot;
    }
}
