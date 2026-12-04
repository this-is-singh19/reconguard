package io.reconguard.reconciliation.anomaly;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/** G4.5: anomaly guard thresholds ({@code reconguard.anomaly.*}). Defaults match the original hard-coded values. */
@ConfigurationProperties(prefix = "reconguard.anomaly")
public record AnomalyProperties(
        Duration burstWindow,
        Integer burstMax,
        Long windowOutcomes,
        Double spikeFactor,
        Double minRate,
        Double ewmaAlpha,
        Double volumeZThreshold,
        Integer volumeWarmupBuckets,
        Duration duplicateWindow,
        Integer duplicateMaxRemembered) {

    public AnomalyProperties {
        if (burstWindow == null) burstWindow = Duration.ofSeconds(10);
        if (burstMax == null) burstMax = 500;
        if (windowOutcomes == null) windowOutcomes = 50L;
        if (spikeFactor == null) spikeFactor = 3.0;
        if (minRate == null) minRate = 0.2;
        if (ewmaAlpha == null) ewmaAlpha = 0.3;
        if (volumeZThreshold == null) volumeZThreshold = 4.0;
        if (volumeWarmupBuckets == null) volumeWarmupBuckets = 5;
        if (duplicateWindow == null) duplicateWindow = Duration.ofMinutes(5);
        if (duplicateMaxRemembered == null) duplicateMaxRemembered = 1000;
        if (burstWindow.isZero() || burstWindow.isNegative() || duplicateWindow.isZero() || duplicateWindow.isNegative()
                || burstMax < 1 || windowOutcomes < 1 || ewmaAlpha <= 0 || ewmaAlpha > 1) {
            throw new IllegalArgumentException("invalid reconguard.anomaly settings");
        }
    }

    public static AnomalyProperties defaults() {
        return new AnomalyProperties(null, null, null, null, null, null, null, null, null, null);
    }
}
