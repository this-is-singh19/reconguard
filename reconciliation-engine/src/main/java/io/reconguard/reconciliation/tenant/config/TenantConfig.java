package io.reconguard.reconciliation.tenant.config;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import io.reconguard.reconciliation.notification.NotificationConfig;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Map;
import java.util.Set;

/**
 * G2.3: per-tenant matching rules, stored as JSON in {@code tenants.config}. Every field is optional in storage; a
 * missing field means "use the global default" (reconguard.matching.*, reconguard.window.*). The value handed to the
 * matching engine is always fully resolved (see {@link #resolved}).
 *
 * @param amountTolerance        max absolute amount difference for a match, in major units
 * @param matchTimeWindowSeconds max time distance between two legs
 * @param gatewaySlaSeconds      how long a leg of that gateway may wait for its counterpart
 * @param autoResolveEnabled     opt-in for AUTO_RESOLVED AI suggestions (null = global default)
 * @param enabledGateways        gateways whose legs are processed; null or empty = all
 * @param notifications          G5.7 notification routing (null = no notifications)
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public record TenantConfig(
        BigDecimal amountTolerance,
        Long matchTimeWindowSeconds,
        Map<String, Long> gatewaySlaSeconds,
        Boolean autoResolveEnabled,
        Set<String> enabledGateways,
        NotificationConfig notifications
) {

    public TenantConfig(BigDecimal amountTolerance, Long matchTimeWindowSeconds, Map<String, Long> gatewaySlaSeconds,
                        Boolean autoResolveEnabled, Set<String> enabledGateways) {
        this(amountTolerance, matchTimeWindowSeconds, gatewaySlaSeconds, autoResolveEnabled, enabledGateways, null);
    }

    public TenantConfig {
        if (amountTolerance != null && amountTolerance.signum() < 0) {
            throw new IllegalArgumentException("amountTolerance must not be negative");
        }
        if (matchTimeWindowSeconds != null && matchTimeWindowSeconds <= 0) {
            throw new IllegalArgumentException("matchTimeWindowSeconds must be positive");
        }
        gatewaySlaSeconds = gatewaySlaSeconds == null ? Map.of() : Map.copyOf(gatewaySlaSeconds);
        gatewaySlaSeconds.forEach((gateway, seconds) -> {
            if (gateway == null || gateway.isBlank() || seconds == null || seconds <= 0) {
                throw new IllegalArgumentException("gatewaySlaSeconds needs a gateway name and a positive number of seconds");
            }
        });
        enabledGateways = enabledGateways == null ? null : Set.copyOf(enabledGateways);
    }

    /** All fields unset: the global defaults apply. */
    public static TenantConfig empty() {
        return new TenantConfig(null, null, null, null, null, null);
    }

    /** Fills every unset matching field from the global defaults. */
    public TenantConfig resolved(BigDecimal defaultTolerance, Duration defaultTimeWindow) {
        return new TenantConfig(
                amountTolerance != null ? amountTolerance : defaultTolerance,
                matchTimeWindowSeconds != null ? matchTimeWindowSeconds : defaultTimeWindow.toSeconds(),
                gatewaySlaSeconds, autoResolveEnabled, enabledGateways, notifications);
    }

    /** Copy with notification secrets masked, for API responses. */
    public TenantConfig masked() {
        return notifications == null ? this : withNotifications(notifications.masked());
    }

    /** Copy whose masked notification placeholders are replaced by the stored values. */
    public TenantConfig keepingStoredSecrets(TenantConfig stored) {
        if (notifications == null || stored == null) {
            return this;
        }
        return withNotifications(notifications.keepingStoredSecrets(stored.notifications));
    }

    private TenantConfig withNotifications(NotificationConfig n) {
        return new TenantConfig(amountTolerance, matchTimeWindowSeconds, gatewaySlaSeconds, autoResolveEnabled,
                enabledGateways, n);
    }

    /** Resolved value; call only on a config returned by {@link #resolved}. */
    @JsonIgnore
    public Duration matchTimeWindow() {
        return Duration.ofSeconds(matchTimeWindowSeconds);
    }

    public boolean isGatewayEnabled(String gateway) {
        return enabledGateways == null || enabledGateways.isEmpty() || gateway == null || gateway.isBlank()
                || enabledGateways.contains(gateway);
    }
}
