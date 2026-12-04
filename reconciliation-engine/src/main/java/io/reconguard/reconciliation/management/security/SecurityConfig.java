package io.reconguard.reconciliation.management.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.SecurityFilterChain;

import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.List;

/**
 * D1/D4: stateless JWT resource server. Actuator and the API docs stay open; everything else needs a valid bearer
 * token, and method-level {@code @PreAuthorize} enforces RECON_VIEWER / RECON_ADMIN. 401/403 are problem+json (D3).
 */
@Configuration
@EnableMethodSecurity
@EnableConfigurationProperties(JwtProperties.class)
public class SecurityConfig {

    @Bean
    SecurityFilterChain managementSecurityFilterChain(HttpSecurity http, ObjectMapper mapper) throws Exception {
        http
                .cors(org.springframework.security.config.Customizer.withDefaults())
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(a -> a
                        .requestMatchers("/actuator/**").permitAll()
                        .requestMatchers("/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll()
                        // dev-profile-only controller (A3.14); not registered in any other profile
                        .requestMatchers("/api/v1/test/**").permitAll()
                        .anyRequest().authenticated())
                .oauth2ResourceServer(o -> o
                        .jwt(j -> j.jwtAuthenticationConverter(jwtAuthenticationConverter()))
                        .authenticationEntryPoint((req, res, ex) -> writeProblem(mapper, req, res, HttpStatus.UNAUTHORIZED,
                                "Authentication required", "A valid bearer token is required."))
                        .accessDeniedHandler((req, res, ex) -> writeProblem(mapper, req, res, HttpStatus.FORBIDDEN,
                                "Access denied", "The token is not allowed to access this resource.")))
                .exceptionHandling(e -> e
                        .accessDeniedHandler((req, res, ex) -> writeProblem(mapper, req, res, HttpStatus.FORBIDDEN,
                                "Access denied", "The token is not allowed to access this resource.")));
        return http.build();
    }

    @Bean
    JwtDecoder jwtDecoder(JwtProperties props) {
        if (props.usesIdentityProvider()) {
            return identityProviderDecoder(props);
        }
        String secret = props.secret();
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalStateException(
                    "reconguard.security.jwt.secret must be set to at least 32 bytes (env RECONGUARD_JWT_SECRET)");
        }
        return NimbusJwtDecoder
                .withSecretKey(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"))
                .macAlgorithm(MacAlgorithm.HS256)
                .build();
    }

    /** G5.4: RS256 verification via the IdP JWKS (lazy fetch, no network at startup); issuer checked when configured. */
    static JwtDecoder identityProviderDecoder(JwtProperties props) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(props.resolvedJwkSetUri()).build();
        if (props.issuerUri() != null && !props.issuerUri().isBlank()) {
            decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer(props.issuerUri()));
        }
        return decoder;
    }

    static JwtAuthenticationConverter jwtAuthenticationConverter() {
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(SecurityConfig::rolesToAuthorities);
        return converter;
    }

    private static Collection<GrantedAuthority> rolesToAuthorities(Jwt jwt) {
        List<String> roles = jwt.getClaimAsStringList("roles");
        if (roles == null && jwt.getClaim("realm_access") instanceof java.util.Map<?, ?> ra
                && ra.get("roles") instanceof Collection<?> c) {
            // G5.4: stock Keycloak tokens carry realm roles here when no "roles" mapper is applied
            roles = c.stream().map(String::valueOf).toList();
        }
        if (roles == null) {
            return List.of();
        }
        return roles.stream()
                .map(r -> r.startsWith("ROLE_") ? r : "ROLE_" + r)
                .<GrantedAuthority>map(SimpleGrantedAuthority::new)
                .toList();
    }

    private static void writeProblem(ObjectMapper mapper, HttpServletRequest req, HttpServletResponse res,
                                     HttpStatus status, String title, String detail) throws IOException {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(status, detail);
        pd.setTitle(title);
        pd.setInstance(URI.create(req.getRequestURI()));
        res.setStatus(status.value());
        res.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        mapper.writeValue(res.getOutputStream(), pd);
    }
}
