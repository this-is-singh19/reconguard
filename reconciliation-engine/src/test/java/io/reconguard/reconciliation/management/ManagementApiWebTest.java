package io.reconguard.reconciliation.management;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import io.reconguard.reconciliation.management.api.KnownIssueController;
import io.reconguard.reconciliation.management.api.ManagementProblemAdvice;
import io.reconguard.reconciliation.management.api.ReconciliationController;
import io.reconguard.reconciliation.management.dto.Dtos.KnownIssueView;
import io.reconguard.reconciliation.management.dto.Dtos.PageResponse;
import io.reconguard.reconciliation.management.dto.Dtos.ReconciliationView;
import io.reconguard.reconciliation.management.dto.Dtos.SummaryResponse;
import io.reconguard.reconciliation.management.security.AuthenticatedTenant;
import io.reconguard.reconciliation.management.security.SecurityConfig;
import io.reconguard.reconciliation.management.service.KnownIssueService;
import io.reconguard.reconciliation.management.service.ManagementExceptions.ConflictException;
import io.reconguard.reconciliation.management.service.ManagementExceptions.EmbeddingUnavailableException;
import io.reconguard.reconciliation.management.service.ManagementExceptions.NotFoundException;
import io.reconguard.reconciliation.management.service.ReconciliationManagementService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** D1-D4: real security chain + controllers + problem+json advice, services mocked (no DB, no Docker). */
@WebMvcTest
@ContextConfiguration(classes = {SecurityConfig.class, AuthenticatedTenant.class, ReconciliationController.class,
        KnownIssueController.class, ManagementProblemAdvice.class})
@TestPropertySource(properties = "reconguard.security.jwt.secret=" + ManagementApiWebTest.SECRET)
class ManagementApiWebTest {

    static final String SECRET = "unit-test-secret-unit-test-secret-0123456789";
    private static final String PROBLEM = "application/problem+json";

    @Autowired
    MockMvc mvc;
    @MockBean
    ReconciliationManagementService reconciliations;
    @MockBean
    KnownIssueService knownIssues;
    @MockBean
    io.reconguard.reconciliation.reporting.ReconciliationExportService exporter;

    private static RequestPostProcessor as(String tenant, String... roles) {
        return jwt().jwt(j -> j.claim("tenantId", tenant))
                .authorities(java.util.Arrays.stream(roles).<org.springframework.security.core.GrantedAuthority>map(r -> new SimpleGrantedAuthority("ROLE_" + r)).toList());
    }

    private static String token(String tenant, List<String> roles) {
        JwtEncoder encoder = new NimbusJwtEncoder(new ImmutableSecret<>(SECRET.getBytes(StandardCharsets.UTF_8)));
        JwtClaimsSet claims = JwtClaimsSet.builder().claim("tenantId", tenant).claim("roles", roles)
                .subject("tester").expiresAt(Instant.now().plusSeconds(300)).build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
    }

    private static ReconciliationView view(String id, String status) {
        return new ReconciliationView(id, "t1", "o1", "ORDER", status, new BigDecimal("10.00"), "USD",
                Instant.parse("2026-01-01T00:00:00Z"), null, Instant.parse("2026-01-01T00:00:01Z"));
    }

    @Test
    @DisplayName("D1: no token -> 401 problem+json")
    void noTokenIs401() throws Exception {
        mvc.perform(get("/api/v1/reconciliations"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM))
                .andExpect(jsonPath("$.status").value(401));
    }

    @Test
    @DisplayName("D1: real HS256 token is verified and roles/tenant claims are honoured")
    void realTokenWorks() throws Exception {
        when(reconciliations.search(eq("t1"), isNull(), isNull(), isNull(), anyInt(), anyInt()))
                .thenReturn(new PageResponse<>(List.of(view("tx1", "FAILED")), 0, 20, 1, 1));
        mvc.perform(get("/api/v1/reconciliations").header("Authorization", "Bearer " + token("t1", List.of("RECON_VIEWER"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].id").value("tx1"));
    }

    @Test
    @DisplayName("D1: token signed with another secret is rejected")
    void forgedTokenIs401() throws Exception {
        JwtEncoder encoder = new NimbusJwtEncoder(new ImmutableSecret<>(new SecretKeySpec(
                "another-secret-another-secret-another-secret".getBytes(StandardCharsets.UTF_8), "HmacSHA256")));
        JwtClaimsSet claims = JwtClaimsSet.builder().claim("tenantId", "t1").claim("roles", List.of("RECON_ADMIN"))
                .expiresAt(Instant.now().plusSeconds(300)).build();
        String forged = encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
        mvc.perform(get("/api/v1/reconciliations").header("Authorization", "Bearer " + forged))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("D1: tenant comes from the JWT claim; a tenantId request header/param is ignored")
    void tenantFromTokenOnly() throws Exception {
        when(reconciliations.search(eq("t1"), any(), any(), any(), anyInt(), anyInt()))
                .thenReturn(new PageResponse<>(List.of(), 0, 20, 0, 0));
        mvc.perform(get("/api/v1/reconciliations?tenantId=evil").header("X-Tenant-Id", "evil")
                        .with(as("t1", "RECON_VIEWER")))
                .andExpect(status().isOk());
        verify(reconciliations).search(eq("t1"), any(), any(), any(), anyInt(), anyInt());
        verify(reconciliations, never()).search(eq("evil"), any(), any(), any(), anyInt(), anyInt());
    }

    @Test
    @DisplayName("D1: token without tenantId claim -> 403 problem+json")
    void missingTenantClaimIs403() throws Exception {
        mvc.perform(get("/api/v1/reconciliations")
                        .with(jwt().jwt(j -> j.claim("sub", "x")).authorities(new SimpleGrantedAuthority("ROLE_RECON_VIEWER"))))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM));
    }

    @Test
    @DisplayName("D4: viewer can read, cannot resolve or write known issues")
    void viewerIsReadOnly() throws Exception {
        when(reconciliations.get("t1", "tx1")).thenReturn(view("tx1", "FAILED"));
        when(reconciliations.summary("t1")).thenReturn(new SummaryResponse("t1", 1, Map.of("FAILED", 1L)));
        when(knownIssues.list()).thenReturn(List.of());

        mvc.perform(get("/api/v1/reconciliations/tx1").with(as("t1", "RECON_VIEWER"))).andExpect(status().isOk());
        mvc.perform(get("/api/v1/metrics/summary").with(as("t1", "RECON_VIEWER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1));
        mvc.perform(get("/api/v1/known-issues").with(as("t1", "RECON_VIEWER"))).andExpect(status().isOk());

        mvc.perform(post("/api/v1/reconciliations/tx1/resolve").with(as("t1", "RECON_VIEWER")))
                .andExpect(status().isForbidden()).andExpect(content().contentTypeCompatibleWith(PROBLEM));
        mvc.perform(post("/api/v1/known-issues").with(as("t1", "RECON_VIEWER")).contentType(MediaType.APPLICATION_JSON)
                        .content(validIssue()))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/api/v1/known-issues/KI-1").with(as("t1", "RECON_VIEWER")))
                .andExpect(status().isForbidden());
        verify(knownIssues, never()).create(any());
        verify(knownIssues, never()).delete(any());
        verify(reconciliations, never()).resolve(any(), any());
    }

    @Test
    @DisplayName("D4: authenticated user with no role is forbidden everywhere")
    void noRoleIsForbidden() throws Exception {
        mvc.perform(get("/api/v1/reconciliations").with(as("t1"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/known-issues").with(as("t1"))).andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("D4: admin can resolve and manage known issues")
    void adminCanWrite() throws Exception {
        when(reconciliations.resolve("t1", "tx1")).thenReturn(view("tx1", "RESOLVED"));
        KnownIssueView created = new KnownIssueView("KI-1", "p", "c", "d", "a", true, Instant.parse("2026-01-01T00:00:00Z"));
        when(knownIssues.create(any())).thenReturn(created);

        mvc.perform(post("/api/v1/reconciliations/tx1/resolve").with(as("t1", "RECON_ADMIN")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("RESOLVED"));
        mvc.perform(post("/api/v1/known-issues").with(as("t1", "RECON_ADMIN")).contentType(MediaType.APPLICATION_JSON)
                        .content(validIssue()))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.issueId").value("KI-1"));
        mvc.perform(delete("/api/v1/known-issues/KI-1").with(as("t1", "RECON_ADMIN")))
                .andExpect(status().isNoContent());
        // admin also reads
        mvc.perform(get("/api/v1/known-issues").with(as("t1", "RECON_ADMIN"))).andExpect(status().isOk());
    }

    @Test
    @DisplayName("D3: errors are problem+json (404, 409, 400 bad body, 400 bad arg, 503, 405)")
    void errorsAreProblemJson() throws Exception {
        when(reconciliations.get("t1", "nope")).thenThrow(new NotFoundException("Reconciliation nope not found"));
        when(reconciliations.resolve("t1", "tx2")).thenThrow(new ConflictException("not FAILED"));
        when(reconciliations.search(eq("t1"), eq("BOGUS"), any(), any(), anyInt(), anyInt()))
                .thenThrow(new IllegalArgumentException("bad status"));
        when(knownIssues.create(any())).thenThrow(new EmbeddingUnavailableException("ollama down", null));

        mvc.perform(get("/api/v1/reconciliations/nope").with(as("t1", "RECON_VIEWER")))
                .andExpect(status().isNotFound()).andExpect(content().contentTypeCompatibleWith(PROBLEM))
                .andExpect(jsonPath("$.title").value("Not found")).andExpect(jsonPath("$.status").value(404));
        mvc.perform(post("/api/v1/reconciliations/tx2/resolve").with(as("t1", "RECON_ADMIN")))
                .andExpect(status().isConflict()).andExpect(content().contentTypeCompatibleWith(PROBLEM));
        mvc.perform(get("/api/v1/reconciliations?status=BOGUS").with(as("t1", "RECON_VIEWER")))
                .andExpect(status().isBadRequest()).andExpect(content().contentTypeCompatibleWith(PROBLEM));
        mvc.perform(post("/api/v1/known-issues").with(as("t1", "RECON_ADMIN")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"patternName\":\"\"}"))
                .andExpect(status().isBadRequest()).andExpect(content().contentTypeCompatibleWith(PROBLEM));
        mvc.perform(get("/api/v1/reconciliations?page=abc").with(as("t1", "RECON_VIEWER")))
                .andExpect(status().isBadRequest()).andExpect(content().contentTypeCompatibleWith(PROBLEM));
        mvc.perform(post("/api/v1/known-issues").with(as("t1", "RECON_ADMIN")).contentType(MediaType.APPLICATION_JSON)
                        .content(validIssue()))
                .andExpect(status().isServiceUnavailable()).andExpect(content().contentTypeCompatibleWith(PROBLEM));
        mvc.perform(delete("/api/v1/reconciliations/tx1").with(as("t1", "RECON_ADMIN")))
                .andExpect(status().isMethodNotAllowed()).andExpect(content().contentTypeCompatibleWith(PROBLEM));
        doThrow(new NotFoundException("gone")).when(knownIssues).delete("KI-9");
        mvc.perform(delete("/api/v1/known-issues/KI-9").with(as("t1", "RECON_ADMIN")))
                .andExpect(status().isNotFound());
    }

    private static String validIssue() {
        return "{\"patternName\":\"Duplicate\",\"category\":\"DUP\",\"description\":\"d\",\"recommendedAction\":\"a\"}";
    }
}
