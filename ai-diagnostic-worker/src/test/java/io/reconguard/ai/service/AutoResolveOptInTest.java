package io.reconguard.ai.service;

import io.reconguard.ai.domain.ResolutionSuggestion;
import io.reconguard.ai.dto.VectorMatchProjection;
import io.reconguard.common.event.TransactionFailureEvent;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** G2.3: tenant opt-in for AUTO_RESOLVED. No Docker. */
class AutoResolveOptInTest {

    private static TransactionFailureEvent event() {
        return new TransactionFailureEvent("tx-1", "tenant-a", "order-1", new BigDecimal("1.00"), "USD",
                "FAILED", "missing pair", Instant.now());
    }

    private static VectorMatchProjection match(double sim) {
        VectorMatchProjection m = mock(VectorMatchProjection.class);
        when(m.getSimilarity()).thenReturn(sim);
        when(m.getIssueId()).thenReturn("ISSUE-1");
        when(m.getPatternName()).thenReturn("p");
        when(m.getRecommendedAction()).thenReturn("TRIGGER_GATEWAY_RETRY: do it");
        return m;
    }

    @Test
    void highConfidenceBecomesAutoClassifiedWhenTenantHasNotOptedIn() {
        ResolutionSuggestionBuilder builder = new ResolutionSuggestionBuilder();
        builder.setAutoResolvePolicy(tenant -> false);
        ResolutionSuggestion s = builder.buildSuggestion(event(), List.of(match(0.97)));
        assertThat(s.getStatus()).isEqualTo("AUTO_CLASSIFIED");
        assertThat(s.isAutoApplied()).isFalse();
        assertThat(s.getReasoning()).contains("not enabled");
    }

    @Test
    void optedInTenantStillAutoResolves() {
        ResolutionSuggestionBuilder builder = new ResolutionSuggestionBuilder();
        builder.setAutoResolvePolicy(tenant -> true);
        assertThat(builder.buildSuggestion(event(), List.of(match(0.97))).getStatus()).isEqualTo("AUTO_RESOLVED");
    }

    @Test
    void policyDoesNotAffectLowerBands() {
        ResolutionSuggestionBuilder builder = new ResolutionSuggestionBuilder();
        builder.setAutoResolvePolicy(tenant -> false);
        assertThat(builder.buildSuggestion(event(), List.of(match(0.80))).getStatus()).isEqualTo("AUTO_CLASSIFIED");
        assertThat(builder.buildSuggestion(event(), List.of(match(0.50))).getStatus()).isEqualTo("NEEDS_REVIEW");
    }

    @Test
    @SuppressWarnings("unchecked")
    void policyReadsTenantConfigFlagFallsBackToGlobalDefaultAndCaches() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForList(anyString(), eq(String.class), eq("on"))).thenReturn(List.of("{\"autoResolveEnabled\":true}"));
        when(jdbc.queryForList(anyString(), eq(String.class), eq("off"))).thenReturn(List.of("{\"autoResolveEnabled\":false}"));
        when(jdbc.queryForList(anyString(), eq(String.class), eq("unset"))).thenReturn(List.of("{}"));
        when(jdbc.queryForList(anyString(), eq(String.class), eq("ghost"))).thenReturn(List.of());
        when(jdbc.queryForList(anyString(), eq(String.class), eq("broken"))).thenThrow(new RuntimeException("db down"));

        TenantAutoResolvePolicy strictDefault = new TenantAutoResolvePolicy(jdbc, false);
        assertThat(strictDefault.isAutoResolveAllowed("on")).isTrue();
        assertThat(strictDefault.isAutoResolveAllowed("off")).isFalse();
        assertThat(strictDefault.isAutoResolveAllowed("unset")).isFalse();
        assertThat(strictDefault.isAutoResolveAllowed("ghost")).isFalse();
        assertThat(strictDefault.isAutoResolveAllowed("broken")).isFalse();

        TenantAutoResolvePolicy lenientDefault = new TenantAutoResolvePolicy(jdbc, true);
        assertThat(lenientDefault.isAutoResolveAllowed("unset")).isTrue();
        assertThat(lenientDefault.isAutoResolveAllowed("off")).isFalse();

        strictDefault.isAutoResolveAllowed("on");
        verify(jdbc, times(1)).queryForList(anyString(), eq(String.class), eq("on"));
    }
}
