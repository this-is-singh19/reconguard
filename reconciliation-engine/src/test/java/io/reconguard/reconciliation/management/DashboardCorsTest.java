package io.reconguard.reconciliation.management;

import io.reconguard.reconciliation.anomaly.AnomalyDetectionService;
import io.reconguard.reconciliation.management.api.AnomalyController;
import io.reconguard.reconciliation.management.security.AuthenticatedTenant;
import io.reconguard.reconciliation.management.security.DashboardCorsConfig;
import io.reconguard.reconciliation.management.security.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest
@ContextConfiguration(classes = {SecurityConfig.class, DashboardCorsConfig.class, AuthenticatedTenant.class,
        AnomalyController.class})
@TestPropertySource(properties = "reconguard.security.jwt.secret=" + ManagementApiWebTest.SECRET)
class DashboardCorsTest {

    @Autowired
    MockMvc mvc;
    @MockBean
    AnomalyDetectionService service;

    @Test
    void devOriginPreflightAllowed() throws Exception {
        mvc.perform(options("/api/v1/anomalies").header("Origin", "http://localhost:4200")
                        .header("Access-Control-Request-Method", "GET")
                        .header("Access-Control-Request-Headers", "authorization"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:4200"));
    }

    @Test
    void otherOriginRejected() throws Exception {
        mvc.perform(options("/api/v1/anomalies").header("Origin", "http://evil.example")
                        .header("Access-Control-Request-Method", "GET"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
    }
}
