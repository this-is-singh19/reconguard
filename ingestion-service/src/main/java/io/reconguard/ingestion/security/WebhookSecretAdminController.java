package io.reconguard.ingestion.security;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;

/**
 * G5.1 rotation endpoint. Guarded by the static {@code X-Admin-Token}; disabled (404) when no admin token is set.
 * The new secret is returned once; the previous secret keeps verifying until {@code previousSecretsRetireAt}.
 */
@RestController
@RequestMapping("/api/v1/admin/webhook-secrets")
public class WebhookSecretAdminController {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final WebhookSecretStore store;
    private final WebhookReplayProperties props;

    public WebhookSecretAdminController(WebhookSecretStore store, WebhookReplayProperties props) {
        this.store = store;
        this.props = props;
    }

    public record RotateRequest(String secret, Long overlapSeconds) {}

    @PostMapping("/{tenantId}/rotate")
    public ResponseEntity<Map<String, Object>> rotate(@PathVariable String tenantId,
                                                      @RequestHeader(value = "X-Admin-Token", required = false) String token,
                                                      @RequestBody(required = false) RotateRequest body) {
        if (props.adminToken() == null || props.adminToken().isBlank()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).build();
        }
        if (token == null || !MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8),
                props.adminToken().getBytes(StandardCharsets.UTF_8))) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        String secret = body != null && body.secret() != null && !body.secret().isBlank() ? body.secret() : generate();
        long overlap = body != null && body.overlapSeconds() != null ? body.overlapSeconds() : 3600;
        if (overlap < 0) {
            return ResponseEntity.badRequest().build();
        }
        Instant retiresAt = store.rotate(tenantId, secret, Duration.ofSeconds(overlap));
        return ResponseEntity.ok(Map.of("tenantId", tenantId, "secret", secret,
                "previousSecretsRetireAt", retiresAt.toString()));
    }

    private static String generate() {
        byte[] b = new byte[32];
        RANDOM.nextBytes(b);
        return HexFormat.of().formatHex(b);
    }
}
