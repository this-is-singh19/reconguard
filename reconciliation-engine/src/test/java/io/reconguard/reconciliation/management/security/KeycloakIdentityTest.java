package io.reconguard.reconciliation.management.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

import java.io.File;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/** G5.4: Keycloak realm export and JWT mapping stay consistent with the management API's roles and tenant claim. */
class KeycloakIdentityTest {

    private static Jwt jwt(Map<String, Object> claims) {
        return new Jwt("t", Instant.now(), Instant.now().plusSeconds(60), Map.of("alg", "RS256"), claims);
    }

    private static Set<String> authorities(Jwt jwt) {
        return SecurityConfig.jwtAuthenticationConverter().convert(jwt).getAuthorities().stream()
                .map(GrantedAuthority::getAuthority).collect(Collectors.toSet());
    }

    @Test
    void rolesClaimMapsToRoleAuthorities() {
        assertThat(authorities(jwt(Map.of("sub", "u", "roles", List.of("RECON_ADMIN")))))
                .containsExactly("ROLE_RECON_ADMIN");
    }

    @Test
    void keycloakRealmAccessRolesAreUsedWhenNoRolesClaim() {
        Jwt token = jwt(Map.of("sub", "u", "realm_access", Map.of("roles", List.of("RECON_VIEWER", "offline_access"))));
        assertThat(authorities(token)).contains("ROLE_RECON_VIEWER");
    }

    @Test
    void jwkSetUriDerivedFromIssuer() {
        JwtProperties p = new JwtProperties(null, "http://localhost:8180/realms/reconguard/", null);
        assertThat(p.usesIdentityProvider()).isTrue();
        assertThat(p.resolvedJwkSetUri())
                .isEqualTo("http://localhost:8180/realms/reconguard/protocol/openid-connect/certs");
        assertThat(new JwtProperties("s", null, "").usesIdentityProvider()).isFalse();
        assertThat(new JwtProperties(null, null, "http://x/jwks").resolvedJwkSetUri()).isEqualTo("http://x/jwks");
    }

    @Test
    void realmExportMatchesRolesAndTenantClaim() throws Exception {
        File f = new File("../config/keycloak/reconguard-realm.json");
        if (!f.exists()) {
            f = new File("config/keycloak/reconguard-realm.json");
        }
        JsonNode realm = new ObjectMapper().readTree(f);

        Set<String> realmRoles = new HashSet<>();
        realm.at("/roles/realm").forEach(r -> realmRoles.add(r.get("name").asText()));
        assertThat(realmRoles).containsExactlyInAnyOrder(Roles.VIEWER, Roles.ADMIN);

        Map<String, String> mapperClaims = new java.util.HashMap<>();
        realm.at("/clients/0/protocolMappers").forEach(m ->
                mapperClaims.put(m.get("name").asText(), m.at("/config/claim.name").asText()));
        assertThat(mapperClaims).containsEntry("tenantId", AuthenticatedTenant.TENANT_CLAIM)
                .containsEntry("roles", "roles");

        Set<String> tenants = new HashSet<>();
        realm.get("users").forEach(u -> {
            tenants.add(u.at("/attributes/tenantId/0").asText());
            u.get("realmRoles").forEach(r -> assertThat(realmRoles).contains(r.asText()));
        });
        assertThat(tenants).containsExactlyInAnyOrder("acme", "globex");
    }
}
