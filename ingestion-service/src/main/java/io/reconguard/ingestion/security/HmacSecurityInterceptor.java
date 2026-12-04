package io.reconguard.ingestion.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.reconguard.common.multitenancy.TenantContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;
import jakarta.servlet.http.HttpServletRequestWrapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import java.util.LinkedHashMap;
import java.util.Map;

@Component
public class HmacSecurityInterceptor implements HandlerInterceptor {

    private static final ObjectMapper PROBLEM_MAPPER = new ObjectMapper();

    private final WebhookSecretStore secretStore;
    private final WebhookReplayProperties replay;
    private final Clock clock;

    @Autowired
    public HmacSecurityInterceptor(WebhookSecretStore secretStore, WebhookReplayProperties replay) {
        this(secretStore, replay, Clock.systemUTC());
    }

    public HmacSecurityInterceptor(WebhookSecretStore secretStore, WebhookReplayProperties replay, Clock clock) {
        this.secretStore = secretStore;
        this.replay = replay;
        this.clock = clock;
    }

    /** Convenience: static secrets only, no replay enforcement unless the client sends X-Timestamp. */
    public HmacSecurityInterceptor(WebhookSecurityProperties securityProperties) {
        this(new WebhookSecretStore(securityProperties), WebhookReplayProperties.defaults(), Clock.systemUTC());
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        String incomingSignature = request.getHeader("X-Signature");

        if (incomingSignature == null || incomingSignature.isBlank()) {
            writeProblem(response, HttpStatus.UNAUTHORIZED, "Missing Signature",
                    "Missing X-Signature header", "missing-signature");
            return false;
        }

        // Fail closed: if the body was not cached by RequestCachingFilter we cannot verify.
        HttpServletRequest current = request;
        while (current instanceof HttpServletRequestWrapper w && !(current instanceof RequestCachingFilter.CachedBodyRequestWrapper)) {
            current = (HttpServletRequest) w.getRequest();
        }
        if (!(current instanceof RequestCachingFilter.CachedBodyRequestWrapper wrapper)) {
            writeProblem(response, HttpStatus.INTERNAL_SERVER_ERROR, "Signature Verification Unavailable",
                    "Request body unavailable for signature verification", "internal-error");
            return false;
        }

        // The tenant is set by TenantInterceptor, which runs first. That tenant's secret verifies the body (A4.1).
        List<String> secrets = secretStore.activeSecrets(TenantContext.getTenantId());
        if (secrets.isEmpty()) {
            writeProblem(response, HttpStatus.UNAUTHORIZED, "Unknown Tenant",
                    "No webhook secret is configured for this tenant", "unknown-tenant");
            return false;
        }

        // G5.1 replay window: signature covers "timestamp.body" and the timestamp must be fresh.
        String body = new String(wrapper.getCachedBody(), StandardCharsets.UTF_8);
        String payload = body;
        String ts = request.getHeader("X-Timestamp");
        if ((ts != null && !ts.isBlank()) || replay.requireTimestamp()) {
            long epoch;
            try {
                epoch = Long.parseLong(ts == null ? "" : ts.trim());
            } catch (NumberFormatException e) {
                writeProblem(response, HttpStatus.UNAUTHORIZED, "Invalid Timestamp",
                        "Missing or invalid X-Timestamp header (epoch seconds)", "invalid-timestamp");
                return false;
            }
            if (Math.abs(clock.instant().getEpochSecond() - epoch) > replay.toleranceSeconds()) {
                writeProblem(response, HttpStatus.UNAUTHORIZED, "Timestamp Outside Replay Window",
                        "X-Timestamp is outside the allowed window", "replay-window");
                return false;
            }
            payload = ts.trim() + "." + body;
        }

        // Two secrets may be active during rotation; accept a match against any (constant-time per compare).
        byte[] incoming = incomingSignature.trim().toLowerCase().getBytes(StandardCharsets.UTF_8);
        boolean matched = false;
        for (String secret : secrets) {
            byte[] expected = HmacUtils.calculateHmac(payload, secret).getBytes(StandardCharsets.UTF_8);
            matched |= MessageDigest.isEqual(expected, incoming);
        }
        if (!matched) {
            writeProblem(response, HttpStatus.FORBIDDEN, "HMAC verification failed",
                    "Invalid webhook signature", "hmac-failure");
            return false;
        }

        return true;
    }

    /** Writes an RFC 7807 body (application/problem+json) so HMAC rejections match the rest of the API. */
    private void writeProblem(HttpServletResponse response, HttpStatus status, String title,
                              String detail, String typeSlug) throws IOException {
        Map<String, Object> problem = new LinkedHashMap<>();
        problem.put("type", "https://api.reconguard.io/errors/" + typeSlug);
        problem.put("title", title);
        problem.put("status", status.value());
        problem.put("detail", detail);
        problem.put("timestamp", Instant.now().toString());

        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.getOutputStream().write(PROBLEM_MAPPER.writeValueAsString(problem).getBytes(StandardCharsets.UTF_8));
        response.getOutputStream().flush();
    }
}