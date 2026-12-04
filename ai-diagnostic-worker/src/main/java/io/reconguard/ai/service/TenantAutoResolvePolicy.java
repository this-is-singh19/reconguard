package io.reconguard.ai.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * G2.3: reads {@code autoResolveEnabled} from {@code tenants.config} (written by the engine's tenant-config API). A
 * tenant without the key gets the global default {@code reconguard.ai.auto-resolve-default} (true keeps the behaviour
 * from before G2.3; set false to make AUTO_RESOLVED strictly opt-in). Cached 30 s. Any read problem falls back to the default.
 */
@Slf4j
@Component
public class TenantAutoResolvePolicy implements AutoResolvePolicy {

    private static final Duration TTL = Duration.ofSeconds(30);
    private static final ObjectMapper JSON = new ObjectMapper();

    private record Entry(boolean allowed, boolean dryRun, Instant loadedAt) {
    }

    private final JdbcTemplate jdbc;
    private final boolean globalDefault;
    private final boolean dryRunDefault;
    private final Clock clock;
    private final Map<String, Entry> cache = new ConcurrentHashMap<>();

    @org.springframework.beans.factory.annotation.Autowired
    public TenantAutoResolvePolicy(JdbcTemplate jdbc,
                                   @Value("${reconguard.ai.auto-resolve-default:true}") boolean globalDefault,
                                   @Value("${reconguard.ai.auto-resolve-dry-run:true}") boolean dryRunDefault) {
        this(jdbc, globalDefault, dryRunDefault, Clock.systemUTC());
    }

    TenantAutoResolvePolicy(JdbcTemplate jdbc, boolean globalDefault) {
        this(jdbc, globalDefault, false, Clock.systemUTC());
    }

    TenantAutoResolvePolicy(JdbcTemplate jdbc, boolean globalDefault, boolean dryRunDefault, Clock clock) {
        this.jdbc = jdbc;
        this.globalDefault = globalDefault;
        this.dryRunDefault = dryRunDefault;
        this.clock = clock;
    }

    @Override
    public boolean isAutoResolveAllowed(String tenantId) {
        return entry(tenantId).allowed();
    }

    /** G4.4: tenant key {@code autoResolveDryRun}; absent means {@code reconguard.ai.auto-resolve-dry-run} (default true). */
    @Override
    public boolean isDryRun(String tenantId) {
        return entry(tenantId).dryRun();
    }

    private Entry entry(String tenantId) {
        Instant now = clock.instant();
        Entry cached = cache.get(tenantId);
        if (cached != null && Duration.between(cached.loadedAt(), now).compareTo(TTL) < 0) {
            return cached;
        }
        Entry loaded = load(tenantId, now);
        cache.put(tenantId, loaded);
        return loaded;
    }

    private Entry load(String tenantId, Instant now) {
        try {
            List<String> rows = jdbc.queryForList("SELECT CAST(config AS TEXT) FROM tenants WHERE tenant_id = ?",
                    String.class, tenantId);
            if (rows.isEmpty() || rows.get(0) == null) {
                return new Entry(globalDefault, dryRunDefault, now);
            }
            JsonNode cfg = JSON.readTree(rows.get(0));
            return new Entry(flag(cfg, "autoResolveEnabled", globalDefault), flag(cfg, "autoResolveDryRun", dryRunDefault), now);
        } catch (Exception e) {
            log.warn("Could not read tenant auto-resolve setting, using defaults. Tenant: {}", tenantId, e);
            return new Entry(globalDefault, dryRunDefault, now);
        }
    }

    private static boolean flag(JsonNode cfg, String key, boolean fallback) {
        JsonNode n = cfg.get(key);
        return n == null || n.isNull() ? fallback : n.asBoolean(fallback);
    }
}
