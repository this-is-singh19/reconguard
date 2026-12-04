package io.reconguard.reconciliation.management;

import io.reconguard.reconciliation.anomaly.AnomalyDetectionService;
import io.reconguard.reconciliation.anomaly.AnomalyDetectionService.AnomalyRow;
import io.reconguard.reconciliation.management.api.AnomalyController;
import io.reconguard.reconciliation.management.api.ManagementProblemAdvice;
import io.reconguard.reconciliation.management.security.AuthenticatedTenant;
import io.reconguard.reconciliation.management.security.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest
@ContextConfiguration(classes = {SecurityConfig.class, AuthenticatedTenant.class, AnomalyController.class,
        ManagementProblemAdvice.class})
@TestPropertySource(properties = "reconguard.security.jwt.secret=" + ManagementApiWebTest.SECRET)
class AnomalyControllerWebTest {

    @Autowired
    MockMvc mvc;
    @MockBean
    AnomalyDetectionService service;

    private static RequestPostProcessor as(String tenant, String... roles) {
        return jwt().jwt(j -> j.claim("tenantId", tenant))
                .authorities(Arrays.stream(roles).<GrantedAuthority>map(r -> new SimpleGrantedAuthority("ROLE_" + r)).toList());
    }

    @Test
    void viewerListsOwnTenantPagedAndClamped() throws Exception {
        when(service.list("t1", 1, 200)).thenReturn(List.of(
                new AnomalyRow(7, "BURST", "MEDIUM", 600.0, "600 events", Instant.parse("2026-01-01T00:00:00Z"))));
        when(service.count("t1")).thenReturn(201L);
        mvc.perform(get("/api/v1/anomalies?page=1&size=9999").with(as("t1", "RECON_VIEWER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(201))
                .andExpect(jsonPath("$.size").value(200))
                .andExpect(jsonPath("$.items[0].kind").value("BURST"));
        verify(service).list("t1", 1, 200);
    }

    @Test
    void unauthenticatedIs401AndNoRoleIs403() throws Exception {
        mvc.perform(get("/api/v1/anomalies")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/anomalies").with(as("t1"))).andExpect(status().isForbidden());
    }

    @Test
    void tokenWithoutTenantClaimIsRejected() throws Exception {
        mvc.perform(get("/api/v1/anomalies").with(jwt().authorities(new SimpleGrantedAuthority("ROLE_RECON_VIEWER"))))
                .andExpect(status().isForbidden());
    }
}
