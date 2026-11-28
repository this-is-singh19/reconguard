package io.reconguard.reconciliation.ratelimit;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@SuppressWarnings({"unchecked", "rawtypes"})
class RedisSlidingWindowRateLimiterTest {

    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final RedisSlidingWindowRateLimiter limiter = new RedisSlidingWindowRateLimiter(redis);

    private void script(List result) {
        when(redis.execute(any(RedisScript.class), anyList(), any(Object[].class))).thenReturn(result);
    }

    @Test
    void allowed() {
        script(List.of(1L, 0L));
        assertTrue(limiter.tryAcquire("t:e", 100, 60).allowed());
    }

    @Test
    void rejectedRoundsRetryUpToSeconds() {
        script(List.of(0L, 1500L));
        var d = limiter.tryAcquire("t:e", 100, 60);
        assertFalse(d.allowed());
        assertEquals(2, d.retryAfterSeconds());
    }

    @Test
    void failsOpenOnRedisError() {
        when(redis.execute(any(RedisScript.class), anyList(), any(Object[].class))).thenThrow(new RuntimeException("down"));
        assertTrue(limiter.tryAcquire("t:e", 100, 60).allowed());
    }
}
