package io.reconguard.reconciliation.management.security;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

/**
 * D1: the tenant of a management request comes only from the verified JWT {@code tenantId} claim,
 * never from a request header or parameter.
 */
@Component
public class AuthenticatedTenant {

    public static final String TENANT_CLAIM = "tenantId";

    public String currentTenantId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof Jwt jwt) {
            String tenant = jwt.getClaimAsString(TENANT_CLAIM);
            if (tenant != null && !tenant.isBlank()) {
                return tenant;
            }
        }
        throw new AccessDeniedException("Token carries no tenantId claim");
    }
}
