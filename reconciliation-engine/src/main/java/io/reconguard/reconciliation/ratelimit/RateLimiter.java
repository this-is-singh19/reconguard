package io.reconguard.reconciliation.ratelimit;

public interface RateLimiter {

    /** retryAfterSeconds: seconds until a slot frees up; 0 when allowed. */
    record Decision(boolean allowed, long retryAfterSeconds) {}

    Decision tryAcquire(String key, int limit, long windowSeconds);
}
