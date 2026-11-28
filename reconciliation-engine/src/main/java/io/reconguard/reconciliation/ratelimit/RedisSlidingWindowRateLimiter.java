package io.reconguard.reconciliation.ratelimit;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/** Sliding window log on a Redis ZSET, evaluated atomically in Lua. Fails open if Redis is unavailable. */
@Component
public class RedisSlidingWindowRateLimiter implements RateLimiter {

    static final String KEY_PREFIX = "reconguard:ratelimit:";

    private static final String LUA = """
            local now = tonumber(ARGV[1])
            local window = tonumber(ARGV[2])
            local limit = tonumber(ARGV[3])
            redis.call('ZREMRANGEBYSCORE', KEYS[1], 0, now - window)
            local count = redis.call('ZCARD', KEYS[1])
            if count < limit then
              redis.call('ZADD', KEYS[1], now, ARGV[4])
              redis.call('PEXPIRE', KEYS[1], window)
              return {1, 0}
            end
            local oldest = redis.call('ZRANGE', KEYS[1], 0, 0, 'WITHSCORES')
            local retry = window
            if oldest[2] then retry = tonumber(oldest[2]) + window - now end
            return {0, retry}
            """;

    @SuppressWarnings("rawtypes")
    private static final DefaultRedisScript<List> SCRIPT = new DefaultRedisScript<>(LUA, List.class);

    private final StringRedisTemplate redis;

    public RedisSlidingWindowRateLimiter(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public Decision tryAcquire(String key, int limit, long windowSeconds) {
        long windowMs = windowSeconds * 1000;
        try {
            List<?> res = redis.execute(SCRIPT, List.of(KEY_PREFIX + key),
                    String.valueOf(System.currentTimeMillis()), String.valueOf(windowMs),
                    String.valueOf(limit), UUID.randomUUID().toString());
            if (res == null || res.size() < 2) {
                return new Decision(true, 0);
            }
            boolean allowed = ((Number) res.get(0)).longValue() == 1L;
            long retryMs = ((Number) res.get(1)).longValue();
            return new Decision(allowed, allowed ? 0 : Math.max(1, (retryMs + 999) / 1000));
        } catch (RuntimeException e) {
            return new Decision(true, 0);
        }
    }
}
