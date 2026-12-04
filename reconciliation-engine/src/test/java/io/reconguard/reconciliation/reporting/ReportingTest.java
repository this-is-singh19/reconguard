package io.reconguard.reconciliation.reporting;

import io.reconguard.reconciliation.domain.TransactionRecord;
import io.reconguard.reconciliation.management.api.ManagementProblemAdvice;
import io.reconguard.reconciliation.management.api.ReconciliationController;
import io.reconguard.reconciliation.management.security.AuthenticatedTenant;
import io.reconguard.reconciliation.management.security.SecurityConfig;
import io.reconguard.reconciliation.management.service.ReconciliationManagementService;
import io.reconguard.reconciliation.repository.TransactionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** G5.8: export streaming (service + endpoint) and the daily summary job. No DB, no Docker. */
@WebMvcTest
@ContextConfiguration(classes = {SecurityConfig.class, AuthenticatedTenant.class, ReconciliationController.class,
        ManagementProblemAdvice.class})
@TestPropertySource(properties = "reconguard.security.jwt.secret=" + ReportingTest.SECRET)
class ReportingTest {

    static final String SECRET = "unit-test-secret-unit-test-secret-0123456789";

    @Autowired
    MockMvc mvc;
    @MockBean
    ReconciliationManagementService reconciliations;
    @MockBean
    ReconciliationExportService exporter;

    private static TransactionRecord tx(String id, String orderId, String status) {
        return TransactionRecord.builder().id(id).tenantId("t1").orderId(orderId).type("ORDER").status(status)
                .amount(new BigDecimal("10.50")).currency("USD").eventTimestamp(Instant.parse("2026-01-01T00:00:00Z"))
                .createdAt(Instant.parse("2026-01-01T00:00:01Z")).build();
    }

    @Test
    void csvStreamsHeaderAndEscapesCells() throws Exception {
        TransactionRepository repo = mock(TransactionRepository.class);
        when(repo.streamForExport("t1", null, null, null))
                .thenReturn(Stream.of(tx("a", "o,1", "MATCHED"), tx("b", "=cmd", "FAILED")));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        long n = new ReconciliationExportService(repo).export("t1", null, null, null, "csv", out);
        String[] lines = out.toString(StandardCharsets.UTF_8).split("\n");
        assertThat(n).isEqualTo(2);
        assertThat(lines[0]).isEqualTo(ReconciliationExportService.CSV_HEADER);
        assertThat(lines[1]).startsWith("a,t1,\"o,1\",ORDER,MATCHED,10.50,USD,");
        assertThat(lines[2]).startsWith("b,t1,'=cmd,");
    }

    @Test
    void jsonIsAValidArray() throws Exception {
        TransactionRepository repo = mock(TransactionRepository.class);
        when(repo.streamForExport("t1", "FAILED", null, null))
                .thenReturn(Stream.of(tx("a", "o\"1", "FAILED"), tx("b", "o2", "FAILED")));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        new ReconciliationExportService(repo).export("t1", "FAILED", null, null, "json", out);
        var tree = new com.fasterxml.jackson.databind.ObjectMapper().readTree(out.toString(StandardCharsets.UTF_8));
        assertThat(tree.size()).isEqualTo(2);
        assertThat(tree.get(0).get("orderId").asText()).isEqualTo("o\"1");
        assertThat(tree.get(0).get("amount").decimalValue()).isEqualByComparingTo("10.50");
    }

    @Test
    void emptyJsonExport() throws Exception {
        TransactionRepository repo = mock(TransactionRepository.class);
        when(repo.streamForExport("t1", null, null, null)).thenReturn(Stream.empty());
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        new ReconciliationExportService(repo).export("t1", null, null, null, "json", out);
        assertThat(out.toString(StandardCharsets.UTF_8)).isEqualTo("[]");
    }

    @Test
    void endpointStreamsForJwtTenantOnly() throws Exception {
        doAnswer(inv -> {
            ((OutputStream) inv.getArgument(5)).write("id\n".getBytes(StandardCharsets.UTF_8));
            return 0L;
        }).when(exporter).export(eq("t1"), isNull(), isNull(), isNull(), eq("csv"), any());
        MvcResult r = mvc.perform(get("/api/v1/reconciliations/export?tenantId=other")
                        .with(jwt().jwt(j -> j.claim("tenantId", "t1"))
                                .authorities(new SimpleGrantedAuthority("ROLE_RECON_VIEWER"))))
                .andExpect(request().asyncStarted()).andReturn();
        mvc.perform(asyncDispatch(r)).andExpect(status().isOk());
        assertThat(r.getResponse().getContentAsString()).isEqualTo("id\n");
        assertThat(r.getResponse().getContentType()).startsWith("text/csv");
        verify(exporter).export(eq("t1"), isNull(), isNull(), isNull(), eq("csv"), any());
    }

    @Test
    void badFormatIs400AndNoTokenIs401() throws Exception {
        mvc.perform(get("/api/v1/reconciliations/export?format=xml")
                        .with(jwt().jwt(j -> j.claim("tenantId", "t1"))
                                .authorities(new SimpleGrantedAuthority("ROLE_RECON_VIEWER"))))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/reconciliations/export")).andExpect(status().isUnauthorized());
    }

    @Test
    void dailySummaryGroupsByTenantAndStatus() {
        TransactionRepository repo = mock(TransactionRepository.class);
        when(repo.countByTenantAndStatusBetween(any(), any())).thenReturn(List.of(
                new Object[]{"t1", "MATCHED", 4L}, new Object[]{"t1", "FAILED", 1L}, new Object[]{"t2", "MATCHED", 2L}));
        Map<String, Map<String, Long>> out = new DailySummaryJob(repo).summarize(LocalDate.parse("2026-01-01"));
        assertThat(out).containsOnlyKeys("t1", "t2");
        assertThat(out.get("t1")).containsEntry("MATCHED", 4L).containsEntry("FAILED", 1L);
        verify(repo).countByTenantAndStatusBetween(Instant.parse("2026-01-01T00:00:00Z"), Instant.parse("2026-01-02T00:00:00Z"));
    }
}
