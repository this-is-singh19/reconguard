package io.reconguard.reconciliation.notification;

/** G5.7: one delivery mechanism. Implementations may throw; the dispatcher isolates failures. */
public interface NotificationChannel {

    String name();

    /** True if the tenant's routing config enables this channel. */
    boolean enabledFor(NotificationConfig config);

    void send(NotificationEvent event, NotificationConfig config) throws Exception;
}
