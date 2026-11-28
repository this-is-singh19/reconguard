package io.reconguard.reconciliation.management.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * D1: HS256 signing secret for management API bearer tokens ({@code reconguard.security.jwt.secret}).
 * No default: startup fails when it is blank or shorter than 32 bytes (fail closed).
 */
@ConfigurationProperties(prefix = "reconguard.security.jwt")
public record JwtProperties(String secret) {
}
