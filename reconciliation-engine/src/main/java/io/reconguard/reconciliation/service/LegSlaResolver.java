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
        return slaFor(tenantId, gateway, null);
    }

    /**
     * G2.3: precedence is the tenant config's per-gateway SLA, then the gateway_profiles row (G1.2), then the
     * default window.
     */
    public Duration slaFor(String tenantId, String gateway, io.reconguard.reconciliation.tenant.config.TenantConfig config) {
        if (gateway == null || gateway.isBlank()) {
            return defaultSla;
        }
        if (config != null) {
            Long seconds = config.gatewaySlaSeconds().get(gateway);
            if (seconds != null && seconds > 0) {
                return Duration.ofSeconds(seconds);
            }
        }
        return profiles.findById(new GatewayProfile.Key(tenantId, gateway))
                .filter(p -> p.getSlaSeconds() > 0)
                .map(p -> Duration.ofSeconds(p.getSlaSeconds()))
                .orElse(defaultSla);
    }
}
