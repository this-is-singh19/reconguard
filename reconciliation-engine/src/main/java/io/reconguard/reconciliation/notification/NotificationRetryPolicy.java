package io.reconguard.reconciliation.notification;

import java.time.Duration;

/**
 * G5.7: bounded exponential backoff for channel delivery. {@code maxAttempts} counts the first try, so 1 means no retry.
 * The delay before retry n (1-based) is {@code initialBackoff * multiplier^(n-1)}, capped at {@code maxBackoff}.
 */
public record NotificationRetryPolicy(int maxAttempts, Duration initialBackoff, double multiplier, Duration maxBackoff) {

    public static final NotificationRetryPolicy NONE =
            new NotificationRetryPolicy(1, Duration.ZERO, 1.0, Duration.ZERO);

    public NotificationRetryPolicy {
        maxAttempts = Math.max(1, maxAttempts);
        multiplier = Math.max(1.0, multiplier);
    }

    public Duration delayBeforeRetry(int retryNumber) {
        double millis = initialBackoff.toMillis() * Math.pow(multiplier, Math.max(0, retryNumber - 1));
        return Duration.ofMillis((long) Math.min(millis, maxBackoff.toMillis()));
    }

    /** Test seam for waiting between attempts. */
    @FunctionalInterface
    public interface Sleeper {
        void sleep(Duration d) throws InterruptedException;
    }
}
