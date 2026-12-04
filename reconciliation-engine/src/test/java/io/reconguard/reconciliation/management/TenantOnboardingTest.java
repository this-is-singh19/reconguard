package io.reconguard.reconciliation.management;

import io.reconguard.reconciliation.audit.AuditService;
import io.reconguard.reconciliation.management.api.ManagementProblemAdvice;
import io.reconguard.reconciliation.management.api.TenantAdminController;
import io.reconguard.reconciliation.management.security.AuthenticatedTenant;
import io.reconguard.reconciliation.management.security.SecurityConfig;
import io.reconguard.reconciliation.tenant.onboarding.TenantOnboardingService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest
@ContextConfiguration(classes = {SecurityConfig.class, AuthenticatedTenant.class, TenantAdminController.class,
        ManagementProblemAdvice.class})
@TestPropertySource(properties = "reconguard.security.jwt.secret=" + ManagementApiWebTest.SECRET)
class TenantOnboardingTest {

    private static final String BODY = "{\"tenantId\":\"acme\",\"name\":\"Acme\"}";

    @Autowired
    MockMvc mvc;
    @MockBean
    TenantOnboardingService service;

    private static RequestPostProcessor as(String role) {
        return jwt().jwt(j -> j.claim("tenantId", "ops")).authorities(new SimpleGrantedAuthority("ROLE_" + role));
    }

    @Test
    void adminCreatesTenant201WithSecret() throws Exception {
        when(service.onboard(eq("acme"), eq("Acme"), any(), anyString()))
                .thenReturn(new TenantOnboardingService.Result("acme", "Acme", true, "s3cret"));
        mvc.perform(post("/api/v1/admin/tenants").with(as("RECON_ADMIN")).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.webhookSecret").value("s3cret"));
    }

    @Test
    void existingTenantIs200WithoutSecret() throws Exception {
        when(service.onboard(eq("acme"), eq("Acme"), any(), anyString()))
                .thenReturn(new TenantOnboardingService.Result("acme", "Acme", false, null));
        mvc.perform(post("/api/v1/admin/tenants").with(as("RECON_ADMIN")).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.created").value(false));
    }

    @Test
    void viewerForbiddenAndAnonymousUnauthorized() throws Exception {
        mvc.perform(post("/api/v1/admin/tenants").with(as("RECON_VIEWER")).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/admin/tenants").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(service);
    }

    @Test
    void invalidInputIs400() throws Exception {
        when(service.onboard(any(), any(), any(), anyString())).thenThrow(new IllegalArgumentException("bad"));
        mvc.perform(post("/api/v1/admin/tenants").with(as("RECON_ADMIN")).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isBadRequest());
    }

    @Test
    void newTenantInsertsHashedSecretAndAudits() throws Exception {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AuditService audit = mock(AuditService.class);
        when(jdbc.queryForObject(anyString(), eq(Integer.class), any(Object[].class))).thenReturn(0);
        var r = new TenantOnboardingService(jdbc, audit).onboard("acme", "Acme", null, "admin1");
        assertTrue(r.created());
        assertEquals(64, r.webhookSecret().length());
        ArgumentCaptor<Object> args = ArgumentCaptor.forClass(Object.class);
        verify(jdbc).update(anyString(), args.capture(), args.capture(), args.capture(), args.capture(), args.capture());
        String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(r.webhookSecret().getBytes(StandardCharsets.UTF_8)));
        assertTrue(args.getAllValues().contains(hash));
        assertFalse(args.getAllValues().contains(r.webhookSecret()));
        verify(audit).record("acme", "admin1", "TENANT_ONBOARDED", "tenant", "acme", "name=Acme");
    }

    @Test
    void existingTenantIsIdempotentNoInsertNoAudit() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AuditService audit = mock(AuditService.class);
        when(jdbc.queryForObject(anyString(), eq(Integer.class), any(Object[].class))).thenReturn(1);
        var r = new TenantOnboardingService(jdbc, audit).onboard("acme", "Acme", null, "admin1");
        assertFalse(r.created());
        assertNull(r.webhookSecret());
        verify(jdbc, never()).update(anyString(), any(Object[].class));
        verifyNoInteractions(audit);
    }

    @Test
    void badInputRejected() {
        var svc = new TenantOnboardingService(mock(JdbcTemplate.class), mock(AuditService.class));
        assertThrows(IllegalArgumentException.class, () -> svc.onboard("a b;", "X", null, "a"));
        assertThrows(IllegalArgumentException.class, () -> svc.onboard("ok", " ", null, "a"));
    }
}
