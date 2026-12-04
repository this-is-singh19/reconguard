package io.reconguard.reconciliation.management;

import io.reconguard.reconciliation.discovery.FailureDiscoveryService;
import io.reconguard.reconciliation.discovery.FailureDiscoveryService.Proposal;
import io.reconguard.reconciliation.management.api.FailurePatternController;
import io.reconguard.reconciliation.management.api.ManagementProblemAdvice;
import io.reconguard.reconciliation.management.security.AuthenticatedTenant;
import io.reconguard.reconciliation.management.security.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.util.Arrays;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest
@ContextConfiguration(classes = {SecurityConfig.class, AuthenticatedTenant.class, FailurePatternController.class,
        ManagementProblemAdvice.class})
@TestPropertySource(properties = "reconguard.security.jwt.secret=" + ManagementApiWebTest.SECRET)
class FailurePatternWebTest {

    @Autowired
    MockMvc mvc;
    @MockBean
    FailureDiscoveryService service;

    private static RequestPostProcessor as(String tenant, String... roles) {
        return jwt().jwt(j -> j.claim("tenantId", tenant))
                .authorities(Arrays.stream(roles).<GrantedAuthority>map(r -> new SimpleGrantedAuthority("ROLE_" + r)).toList());
    }

    private static Proposal p(String status) {
        return new Proposal(3, status, "n", "d", 6, "a", null, null, null, null);
    }

    @Test
    void viewerListsOwnTenant() throws Exception {
        when(service.list("t1", "PENDING")).thenReturn(List.of(p("PENDING")));
        mvc.perform(get("/api/v1/failure-patterns?status=PENDING").with(as("t1", "RECON_VIEWER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].id").value(3));
    }

    @Test
    void adminApproves() throws Exception {
        when(service.approve(any(), any(Long.class), any(), any())).thenReturn(p("APPROVED"));
        mvc.perform(post("/api/v1/failure-patterns/3/approve").with(as("t1", "RECON_ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"category\":\"DUP\",\"recommendedAction\":\"x\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("APPROVED"));
    }

    @Test
    void viewerCannotApproveOrReject() throws Exception {
        mvc.perform(post("/api/v1/failure-patterns/3/approve").with(as("t1", "RECON_VIEWER"))
                .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/failure-patterns/3/reject").with(as("t1", "RECON_VIEWER")))
                .andExpect(status().isForbidden());
        verifyNoInteractions(service);
    }

    @Test
    void adminRejects() throws Exception {
        when(service.reject(any(), any(Long.class), any())).thenReturn(p("REJECTED"));
        mvc.perform(post("/api/v1/failure-patterns/3/reject").with(as("t1", "RECON_ADMIN")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("REJECTED"));
        verify(service).reject(any(), any(Long.class), any());
    }
}
