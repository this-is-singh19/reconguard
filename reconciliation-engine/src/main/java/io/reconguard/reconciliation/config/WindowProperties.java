package io.reconguard.reconciliation.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * PC.3: lifetime of unmatched legs, all configurable.
 * <ul>
 *   <li>{@code bufferTtl}: how long a leg stays in the Redis window buffer (fast path).</li>
 *   <li>{@code expiry}: age after which an UNRESOLVED leg in Postgres is failed by the sweeper.</li>
 *   <li>{@code sweeperInterval}: how often the sweeper runs (see {@code reconguard.sweeper.interval-ms}).</li>
 * </ul>
 */
@ConfigurationProperties(prefix = "reconguard.window")
public record WindowProperties(Duration bufferTtl, Duration expiry) {
    public WindowProperties {
        if (bufferTtl == null) bufferTtl = Duration.ofSeconds(35);
        if (expiry == null) expiry = Duration.ofMinutes(5);
        if (bufferTtl.isZero() || bufferTtl.isNegative() || expiry.isZero() || expiry.isNegative()) {
            throw new IllegalArgumentException("reconguard.window durations must be positive");
        }
    }
}
