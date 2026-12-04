package io.reconguard.ingestion.security;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * G5.1: per-tenant secrets with validity windows, so two secrets can be active during a rotation.
 * Seeded from {@link WebhookSecurityProperties} (valid indefinitely). In-memory: rotations are lost on restart
 * and are per instance (persistence is a known follow-up).
 */
@Component
public class WebhookSecretStore {

    public record Entry(String secret, Instant validFrom, Instant validTo) {
        boolean activeAt(Instant now) {
            return !now.isBefore(validFrom) && (validTo == null || now.isBefore(validTo));
        }
    }

    private final Map<String, List<Entry>> byTenant = new ConcurrentHashMap<>();
    private final Clock clock;

    @Autowired
    public WebhookSecretStore(WebhookSecurityProperties props) {
        this(props, Clock.systemUTC());
    }

    public WebhookSecretStore(WebhookSecurityProperties props, Clock clock) {
        this.clock = clock;
        props.secrets().forEach((tenant, secret) ->
                byTenant.computeIfAbsent(tenant, t -> new CopyOnWriteArrayList<>())
                        .add(new Entry(secret, Instant.EPOCH, null)));
    }

    /** All secrets currently valid for the tenant (empty when unknown). */
    public List<String> activeSecrets(String tenantId) {
        if (tenantId == null) return List.of();
        Instant now = clock.instant();
        List<Entry> entries = byTenant.get(tenantId);
        if (entries == null) return List.of();
        List<String> out = new ArrayList<>();
        for (Entry e : entries) {
            if (e.activeAt(now)) out.add(e.secret());
        }
        return out;
    }

    /**
     * Adds {@code newSecret} (valid now) and retires every currently open-ended secret after {@code overlap}.
     * During the overlap both old and new signatures verify. Returns when the previous secrets retire.
     */
    public synchronized Instant rotate(String tenantId, String newSecret, Duration overlap) {
        Instant now = clock.instant();
        Instant retireAt = now.plus(overlap);
        List<Entry> entries = byTenant.computeIfAbsent(tenantId, t -> new CopyOnWriteArrayList<>());
        List<Entry> updated = new ArrayList<>();
        for (Entry e : entries) {
            if (e.validTo() != null && !e.validTo().isAfter(now)) continue; // drop expired
            boolean open = e.validTo() == null;
            updated.add(open ? new Entry(e.secret(), e.validFrom(), retireAt) : e);
        }
        updated.add(new Entry(newSecret, now, null));
        entries.clear();
        entries.addAll(updated);
        return retireAt;
    }
}
