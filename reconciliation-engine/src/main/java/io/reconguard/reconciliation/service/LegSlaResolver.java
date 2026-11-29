package io.reconguard.reconciliation.service;

import io.reconguard.reconciliation.config.WindowProperties;
import io.reconguard.reconciliation.domain.GatewayProfile;
import io.reconguard.reconciliation.repository.GatewayProfileRepository;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * G1.2: how long a leg may wait for its counterpart. A per-tenant, per-gateway profile wins; otherwise the
 * default {@code reconguard.window.expiry} applies. SEPA/ACH/BNPL gateways get a profile of hours or days.
 */
@Component
public class LegSlaResolver {

    private final GatewayProfileRepository profiles;
    private final Duration defaultSla;

    public LegSlaResolver(GatewayProfileRepository profiles, WindowProperties windowProperties) {
        this.profiles = profiles;
        this.defaultSla = windowProperties.expiry();
    }

    public Duration slaFor(String tenantId, String gateway) {
        if (gateway == null || gateway.isBlank()) {
            return defaultSla;
        }
        return profiles.findById(new GatewayProfile.Key(tenantId, gateway))
                .filter(p -> p.getSlaSeconds() > 0)
                .map(p -> Duration.ofSeconds(p.getSlaSeconds()))
                .orElse(defaultSla);
    }
}
