package io.reconguard.reconciliation.tenant.config;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.reconguard.reconciliation.config.MatchingToleranceConfig;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * G2.3: resolves the effective matching rules of a tenant. Reads {@code tenants.config}, fills gaps from the global
 * {@link MatchingToleranceConfig}, caches per tenant for {@link #CACHE_TTL}. A save evicts the local cache and publishes
 * a {@link TenantConfigChangedEvent}; other engine instances pick the change up when their TTL expires (at most one TTL
 * of staleness). A stored value that cannot be parsed is logged and ignored: matching falls back to the defaults.
 */
@Slf4j
@Service
public class TenantConfigService {

    public static final Duration CACHE_TTL = Duration.ofSeconds(30);

    private static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules();

    private record Entry(TenantConfig config, Instant loadedAt) {
    }

    private final TenantConfigRepository repository;
    private final MatchingToleranceConfig defaults;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final Map<String, Entry> cache = new ConcurrentHashMap<>();

    @Autowired
    public TenantConfigService(TenantConfigRepository repository, MatchingToleranceConfig defaults,
                               ApplicationEventPublisher events) {
        this(repository, defaults, events, Clock.systemUTC());
    }

    TenantConfigService(TenantConfigRepository repository, MatchingToleranceConfig defaults,
                        ApplicationEventPublisher events, Clock clock) {
        this.repository = repository;
        this.defaults = defaults;
        this.events = events;
        this.clock = clock;
    }

    /** Fully resolved config (no null tolerance or time window). */
    public TenantConfig get(String tenantId) {
        Instant now = clock.instant();
        Entry entry = cache.get(tenantId);
        if (entry != null && Duration.between(entry.loadedAt(), now).compareTo(CACHE_TTL) < 0) {
            return entry.config();
        }
        TenantConfig loaded = load(tenantId).resolved(defaults.maxAmountDifference(), defaults.maxTimeWindow());
        cache.put(tenantId, new Entry(loaded, now));
        return loaded;
    }

    /** The stored config exactly as saved (unset fields stay null), for the management API. */
    public TenantConfig getStored(String tenantId) {
        return load(tenantId);
    }

    /** Validates (done by the record), stores, evicts and announces. Returns false for an unknown tenant. */
    public boolean update(String tenantId, TenantConfig config) {
        String json;
        try {
            json = JSON.writeValueAsString(config);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Config cannot be serialized", e);
        }
        if (!repository.saveJson(tenantId, json)) {
            return false;
        }
        cache.remove(tenantId);
        events.publishEvent(new TenantConfigChangedEvent(tenantId, config));
        log.info("Tenant config updated. Tenant: {}", tenantId);
        return true;
    }

    private TenantConfig load(String tenantId) {
        Optional<String> json = repository.findJson(tenantId);
        if (json.isEmpty()) {
            return TenantConfig.empty();
        }
        try {
            return JSON.readValue(json.get(), TenantConfig.class);
        } catch (Exception e) {
            log.error("Ignoring unreadable tenant config, using defaults. Tenant: {}", tenantId, e);
            return TenantConfig.empty();
        }
    }
}
