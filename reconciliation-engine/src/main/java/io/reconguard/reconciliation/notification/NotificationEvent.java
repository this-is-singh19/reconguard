package io.reconguard.reconciliation.notification;

import java.time.Instant;

/** G5.7: something an operator should hear about. Published as a Spring ApplicationEvent. */
public record NotificationEvent(String tenantId, Kind kind, String severity, String title, String message, Instant at) {

    public enum Kind { NEEDS_REVIEW, ANOMALY, DLQ_GROWTH }
}
