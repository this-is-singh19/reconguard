package io.reconguard.reconciliation.ratelimit;

import io.reconguard.common.multitenancy.TenantContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.HandlerInterceptor;

import java.nio.charset.StandardCharsets;

/** Limits per {tenantId}:{endpoint}; 429 + Retry-After + RFC 7807 problem+json when exceeded. */
public class RateLimitInterceptor implements HandlerInterceptor {

    private final RateLimiter limiter;
    private final RateLimitProperties props;

    public RateLimitInterceptor(RateLimiter limiter, RateLimitProperties props) {
        this.limiter = limiter;
        this.props = props;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws Exception {
        if (!props.isEnabled()) {
            return true;
        }
        String tenant = TenantContext.getTenantId();
        if (tenant == null || tenant.isBlank()) {
            tenant = request.getHeader("X-Tenant-Id");
        }
        if (tenant == null || tenant.isBlank()) {
            tenant = "anonymous";
        }
        String endpoint = request.getMethod() + " " + request.getRequestURI();
        RateLimitProperties.Tier tier = props.tierFor(tenant);
        int limit = props.limitFor(tier);

        RateLimiter.Decision d = limiter.tryAcquire(tenant + ":" + endpoint, limit, props.getWindowSeconds());
        response.setHeader("X-RateLimit-Limit", String.valueOf(limit));
        if (d.allowed()) {
            return true;
        }
        response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
        response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(d.retryAfterSeconds()));
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        String body = "{\"type\":\"about:blank\",\"title\":\"Too Many Requests\",\"status\":429,"
                + "\"detail\":\"Rate limit of " + limit + " requests per " + props.getWindowSeconds()
                + "s exceeded for tier " + tier + ".\",\"instance\":\"" + escape(request.getRequestURI())
                + "\",\"retryAfterSeconds\":" + d.retryAfterSeconds() + "}";
        response.getWriter().write(body);
        return false;
    }

    private static String escape(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
