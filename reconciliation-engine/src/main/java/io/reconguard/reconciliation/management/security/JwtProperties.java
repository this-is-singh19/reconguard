package io.reconguard.reconciliation.management.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * D1: management API bearer-token verification ({@code reconguard.security.jwt.*}).
 * Default: HS256 {@code secret} (no default; startup fails when blank or shorter than 32 bytes, fail closed).
 * G5.4: when {@code issuerUri} (and optionally {@code jwkSetUri}) is set, tokens are verified against the identity
 * provider's JWKS (RS256) instead, and {@code secret} is ignored.
 */
@ConfigurationProperties(prefix = "reconguard.security.jwt")
public record JwtProperties(String secret, String issuerUri, String jwkSetUri) {

    boolean usesIdentityProvider() {
        return hasText(issuerUri) || hasText(jwkSetUri);
    }

    /** Explicit JWKS URI, else the Keycloak/OIDC default derived from the issuer. */
    String resolvedJwkSetUri() {
        if (hasText(jwkSetUri)) {
            return jwkSetUri;
        }
        return issuerUri.replaceAll("/+$", "") + "/protocol/openid-connect/certs";
    }

    private static boolean hasText(String s) {
        return s != null && !s.isBlank();
    }
}
