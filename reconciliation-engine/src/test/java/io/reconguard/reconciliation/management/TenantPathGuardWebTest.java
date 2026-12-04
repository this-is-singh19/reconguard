package io.reconguard.reconciliation.management;

import io.reconguard.reconciliation.management.api.ManagementProblemAdvice;
import io.reconguard.reconciliation.management.security.AuthenticatedTenant;
import io.reconguard.reconciliation.management.security.SecurityConfig;
import io.reconguard.reconciliation.management.security.TenantPathGuard;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** G5.2: path {tenantId} must equal the JWT claim (no Docker, no DB). */
@WebMvcTest
@ContextConfiguration(classes = {SecurityConfig.class, AuthenticatedTenant.class, TenantPathGuard.class,
        ManagementProblemAdvice.class, TenantPathGuardWebTest.Probe.class})
@TestPropertySource(properties = "reconguard.security.jwt.secret=unit-test-secret-unit-test-secret-0123456789")
class TenantPathGuardWebTest {

    @RestController
    static class Probe {
        @GetMapping("/api/v1/tenants/{tenantId}/ping")
        String ping(@PathVariable String tenantId) {
            return tenantId;
        }

        @GetMapping("/api/v1/plain")
        String plain() {
            return "ok";
        }
    }

    @Autowired
    MockMvc mvc;

    @Test
    void matchingTenantPasses() throws Exception {
        mvc.perform(get("/api/v1/tenants/t1/ping").with(jwt().jwt(j -> j.claim("tenantId", "t1"))))
                .andExpect(status().isOk()).andExpect(content().string("t1"));
    }

    @Test
    void mismatchedTenantIs403ProblemJson() throws Exception {
        mvc.perform(get("/api/v1/tenants/t2/ping").with(jwt().jwt(j -> j.claim("tenantId", "t1"))))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.status").value(403));
    }

    @Test
    void routeWithoutPathVariableUnaffected() throws Exception {
        mvc.perform(get("/api/v1/plain").with(jwt().jwt(j -> j.claim("tenantId", "t1"))))
                .andExpect(status().isOk());
    }
}
