package io.reconguard.reconciliation.anomaly;

import java.time.Instant;

/** G4.5: one detected anomaly. {@code score} is detector specific (z-score, rate, count). */
public record AnomalyEvent(String tenantId, Kind kind, Severity severity, double score, String details, Instant detectedAt) {

    public enum Kind { VOLUME_SPIKE, MISMATCH_RATE_SPIKE, BURST, NEAR_DUPLICATE_PAYMENT }

    public enum Severity { LOW, MEDIUM, HIGH }
}
