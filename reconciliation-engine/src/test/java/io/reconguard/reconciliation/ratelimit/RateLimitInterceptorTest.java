package io.reconguard.reconciliation.ratelimit;

import io.reconguard.common.multitenancy.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class RateLimitInterceptorTest {

    private final RateLimiter limiter = mock(RateLimiter.class);
    private final RateLimitProperties props = new RateLimitProperties();
    private final RateLimitInterceptor interceptor = new RateLimitInterceptor(limiter, props);

    @AfterEach
    void clear() { TenantContext.clear(); }

    @Test
    void allowedPassesThroughWithTierLimitAndKey() throws Exception {
        props.setTenantTiers(Map.of("t-pro", RateLimitProperties.Tier.PRO));
        TenantContext.setTenantId("t-pro");
        when(limiter.tryAcquire(anyString(), anyInt(), anyLong())).thenReturn(new RateLimiter.Decision(true, 0));
        var req = new MockHttpServletRequest("GET", "/api/v1/failures");
        var res = new MockHttpServletResponse();

        assertTrue(interceptor.preHandle(req, res, new Object()));
        verify(limiter).tryAcquire("t-pro:GET /api/v1/failures", 1000, 60);
    }

    @Test
    void unknownTenantDefaultsToFree() throws Exception {
        TenantContext.setTenantId("t-x");
        when(limiter.tryAcquire(anyString(), anyInt(), anyLong())).thenReturn(new RateLimiter.Decision(true, 0));
        interceptor.preHandle(new MockHttpServletRequest("GET", "/api/v1/a"), new MockHttpServletResponse(), new Object());
        verify(limiter).tryAcquire(anyString(), eq(100), eq(60L));
    }

    @Test
    void enterpriseConfigurable() throws Exception {
        props.setEnterpriseLimit(5000);
        props.setTenantTiers(Map.of("big", RateLimitProperties.Tier.ENTERPRISE));
        TenantContext.setTenantId("big");
        when(limiter.tryAcquire(anyString(), anyInt(), anyLong())).thenReturn(new RateLimiter.Decision(true, 0));
        interceptor.preHandle(new MockHttpServletRequest("GET", "/api/v1/a"), new MockHttpServletResponse(), new Object());
        verify(limiter).tryAcquire(anyString(), eq(5000), eq(60L));
    }

    @Test
    void rejectedReturns429ProblemJsonWithRetryAfter() throws Exception {
        TenantContext.setTenantId("t1");
        when(limiter.tryAcquire(anyString(), anyInt(), anyLong())).thenReturn(new RateLimiter.Decision(false, 17));
        var res = new MockHttpServletResponse();

        assertFalse(interceptor.preHandle(new MockHttpServletRequest("GET", "/api/v1/failures"), res, new Object()));
        assertEquals(429, res.getStatus());
        assertEquals("17", res.getHeader("Retry-After"));
        assertTrue(res.getContentType().startsWith("application/problem+json"));
        assertTrue(res.getContentAsString().contains("\"status\":429"));
    }

    @Test
    void disabledSkipsLimiter() throws Exception {
        props.setEnabled(false);
        assertTrue(interceptor.preHandle(new MockHttpServletRequest("GET", "/api/v1/a"), new MockHttpServletResponse(), new Object()));
        verifyNoInteractions(limiter);
    }
}
