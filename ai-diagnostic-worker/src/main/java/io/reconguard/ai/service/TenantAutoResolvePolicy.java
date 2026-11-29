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

    private record Entry(boolean allowed, Instant loadedAt) {
    }

    private final JdbcTemplate jdbc;
    private final boolean globalDefault;
    private final Clock clock;
    private final Map<String, Entry> cache = new ConcurrentHashMap<>();

    @org.springframework.beans.factory.annotation.Autowired
    public TenantAutoResolvePolicy(JdbcTemplate jdbc,
                                   @Value("${reconguard.ai.auto-resolve-default:true}") boolean globalDefault) {
        this(jdbc, globalDefault, Clock.systemUTC());
    }

    TenantAutoResolvePolicy(JdbcTemplate jdbc, boolean globalDefault, Clock clock) {
        this.jdbc = jdbc;
        this.globalDefault = globalDefault;
        this.clock = clock;
    }

    @Override
    public boolean isAutoResolveAllowed(String tenantId) {
        Instant now = clock.instant();
        Entry cached = cache.get(tenantId);
        if (cached != null && Duration.between(cached.loadedAt(), now).compareTo(TTL) < 0) {
            return cached.allowed();
        }
        boolean allowed = load(tenantId);
        cache.put(tenantId, new Entry(allowed, now));
        return allowed;
    }

    private boolean load(String tenantId) {
        try {
            List<String> rows = jdbc.queryForList("SELECT CAST(config AS TEXT) FROM tenants WHERE tenant_id = ?",
                    String.class, tenantId);
            if (rows.isEmpty() || rows.get(0) == null) {
                return globalDefault;
            }
            JsonNode flag = JSON.readTree(rows.get(0)).get("autoResolveEnabled");
            return flag == null || flag.isNull() ? globalDefault : flag.asBoolean(globalDefault);
        } catch (Exception e) {
            log.warn("Could not read tenant auto-resolve setting, using default {}. Tenant: {}", globalDefault, tenantId, e);
            return globalDefault;
        }
    }
}
