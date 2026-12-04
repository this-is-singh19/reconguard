package io.reconguard.reconciliation.tenant.onboarding;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.reconguard.reconciliation.audit.AuditService;
import io.reconguard.reconciliation.tenant.config.TenantConfig;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.regex.Pattern;

/**
 * G5.9: creates a tenant row with default config and a generated webhook secret (only its SHA-256 is stored), audited.
 * Idempotent: an existing tenant id returns {@code created=false} and never reveals or rotates a secret. Per-tenant
 * partitions do not exist (A1.8 partitions by time only), so there is nothing to create; Kafka ACLs/quotas are a
 * documented manual step (ADR 0044).
 */
@Service
public class TenantOnboardingService {

    public static final Pattern TENANT_ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");
    private static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules();
    private static final SecureRandom RANDOM = new SecureRandom();

    /** {@code webhookSecret} is non-null only when {@code created}; it is never retrievable again. */
    public record Result(String tenantId, String name, boolean created, String webhookSecret) {
    }

    private final JdbcTemplate jdbc;
    private final AuditService audit;

    public TenantOnboardingService(JdbcTemplate jdbc, AuditService audit) {
        this.jdbc = jdbc;
        this.audit = audit;
    }

    public Result onboard(String tenantId, String name, TenantConfig config, String actor) {
        if (tenantId == null || !TENANT_ID.matcher(tenantId).matches()) {
            throw new IllegalArgumentException("tenantId must match [A-Za-z0-9_-]{1,64}");
        }
        if (name == null || name.isBlank() || name.length() > 100) {
            throw new IllegalArgumentException("name is required (max 100 chars)");
        }
        Integer existing = jdbc.queryForObject("SELECT COUNT(*) FROM tenants WHERE tenant_id = ?", Integer.class, tenantId);
        if (existing != null && existing > 0) {
            return new Result(tenantId, name.strip(), false, null);
        }
        String secret = generateSecret();
        try {
            jdbc.update("INSERT INTO tenants (tenant_id, name, config, webhook_secret_hash, onboarded_by) "
                            + "VALUES (?, ?, CAST(? AS JSONB), ?, ?)",
                    tenantId, name.strip(), configJson(config), sha256(secret), actor);
        } catch (DuplicateKeyException race) {
            return new Result(tenantId, name.strip(), false, null);
        }
        audit.record(tenantId, actor, "TENANT_ONBOARDED", "tenant", tenantId, "name=" + name.strip());
        return new Result(tenantId, name.strip(), true, secret);
    }

    private static String configJson(TenantConfig config) {
        try {
            return JSON.writeValueAsString(config == null ? TenantConfig.empty() : config);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Config cannot be serialized", e);
        }
    }

    private static String generateSecret() {
        byte[] b = new byte[32];
        RANDOM.nextBytes(b);
        return HexFormat.of().formatHex(b);
    }

    static String sha256(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
