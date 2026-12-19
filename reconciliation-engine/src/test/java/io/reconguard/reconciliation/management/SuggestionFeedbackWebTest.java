package io.reconguard.reconciliation.management;

import io.reconguard.reconciliation.management.api.ManagementProblemAdvice;
import io.reconguard.reconciliation.management.api.SuggestionFeedbackController;
import io.reconguard.reconciliation.management.security.AuthenticatedTenant;
import io.reconguard.reconciliation.management.security.SecurityConfig;
import io.reconguard.reconciliation.management.service.ManagementExceptions.NotFoundException;
import io.reconguard.reconciliation.management.service.SuggestionFeedbackService;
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
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest
@ContextConfiguration(classes = {SecurityConfig.class, AuthenticatedTenant.class, SuggestionFeedbackController.class,
        ManagementProblemAdvice.class})
@TestPropertySource(properties = "reconguard.security.jwt.secret=" + ManagementApiWebTest.SECRET)
class SuggestionFeedbackWebTest {

    private static final String ACCEPTED = """
            {"verdict":"ACCEPTED"}""";

    @Autowired
    MockMvc mvc;
    @MockBean
    SuggestionFeedbackService service;
    @MockBean
    io.reconguard.reconciliation.management.service.AutoResolveUndoService undoService;

    @Test
    void undoAutoResolveIsAdminOnlyAndTenantScoped() throws Exception {
        mvc.perform(post("/api/v1/suggestions/sug-1/undo-auto-resolve").with(as("t1", "RECON_ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"wrong\"}"))
                .andExpect(status().isNoContent());
        verify(undoService).undo(eq("t1"), eq("sug-1"), any(), eq("wrong"));
        mvc.perform(post("/api/v1/suggestions/sug-1/undo-auto-resolve").with(as("t1", "RECON_VIEWER")))
                .andExpect(status().isForbidden());
    }

    private static RequestPostProcessor as(String tenant, String... roles) {
        return jwt().jwt(j -> j.claim("tenantId", tenant))
                .authorities(Arrays.stream(roles).<GrantedAuthority>map(r -> new SimpleGrantedAuthority("ROLE_" + r)).toList());
    }

    @Test
    void adminSubmitsFeedbackForOwnTenantOnly() throws Exception {
        mvc.perform(post("/api/v1/suggestions/sug-1/feedback").with(as("t1", "RECON_ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"verdict":"CORRECTED","correctedIssueId":"ISSUE-002","comment":"c"}"""))
                .andExpect(status().isNoContent());
        verify(service).submit(eq("t1"), eq("sug-1"), eq("CORRECTED"), eq("ISSUE-002"), eq("c"), any());
    }

    @Test
    void viewerCannotWriteButCanReadStats() throws Exception {
        mvc.perform(post("/api/v1/suggestions/sug-1/feedback").with(as("t1", "RECON_VIEWER"))
                        .contentType(MediaType.APPLICATION_JSON).content(ACCEPTED))
                .andExpect(status().isForbidden());
        when(service.stats("t1")).thenReturn(new SuggestionFeedbackService.Stats(
                List.of(new SuggestionFeedbackService.TierStats("AUTO_RESOLVED", 20, 19, 0.95)), 0.95));
        mvc.perform(get("/api/v1/suggestions/feedback/stats").with(as("t1", "RECON_VIEWER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.autoResolvedPrecision").value(0.95))
                .andExpect(jsonPath("$.tiers[0].tier").value("AUTO_RESOLVED"));
    }

    @Test
    void suggestionListIsTenantScopedAndReadableByViewers() throws Exception {
        when(service.list("t1", "NEEDS_REVIEW", 20)).thenReturn(List.of(new SuggestionFeedbackService.SuggestionRow(
                "sug-9", "tx-9", "NEEDS_REVIEW", 0.62, null, "why", "do it", false, "REJECTED", null)));
        mvc.perform(get("/api/v1/suggestions?status=NEEDS_REVIEW&size=20").with(as("t1", "RECON_VIEWER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].suggestionId").value("sug-9"))
                .andExpect(jsonPath("$[0].verdict").value("REJECTED"));
        verify(service).list("t1", "NEEDS_REVIEW", 20);
    }

    @Test
    void unknownSuggestionIs404AndBadVerdictIs400() throws Exception {
        doThrow(new NotFoundException("nope")).when(service).submit(any(), eq("missing"), any(), any(), any(), any());
        mvc.perform(post("/api/v1/suggestions/missing/feedback").with(as("t1", "RECON_ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON).content(ACCEPTED))
                .andExpect(status().isNotFound());
        doThrow(new IllegalArgumentException("bad")).when(service).submit(any(), eq("s2"), any(), any(), any(), any());
        mvc.perform(post("/api/v1/suggestions/s2/feedback").with(as("t1", "RECON_ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON).content(ACCEPTED))
                .andExpect(status().isBadRequest());
    }
}
