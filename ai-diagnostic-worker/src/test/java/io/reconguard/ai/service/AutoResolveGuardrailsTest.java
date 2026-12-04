package io.reconguard.ai.service;

import io.reconguard.ai.domain.ResolutionSuggestion;
import io.reconguard.ai.dto.VectorMatchProjection;
import io.reconguard.common.ai.AutoResolveGuardrails;
import io.reconguard.common.event.TransactionFailureEvent;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** G4.4: allow-list, dry-run, audit. No Docker. */
class AutoResolveGuardrailsTest {

    private static TransactionFailureEvent event() {
        return new TransactionFailureEvent("tx-1", "t", "o-1", new BigDecimal("1.00"), "USD", "FAILED", "x", Instant.now());
    }

    private static VectorMatchProjection match(double sim, String action) {
        VectorMatchProjection m = mock(VectorMatchProjection.class);
        when(m.getSimilarity()).thenReturn(sim);
        when(m.getIssueId()).thenReturn("ISSUE-1");
        when(m.getPatternName()).thenReturn("p");
        when(m.getRecommendedAction()).thenReturn(action);
        return m;
    }

    @Test
    void allowListMapsSeededActions() {
        assertThat(AutoResolveGuardrails.allowedType("TRIGGER_GATEWAY_RETRY: poll")).isEqualTo("RETRY");
        assertThat(AutoResolveGuardrails.allowedType("EXTEND_HOLD_WINDOW: requeue")).isEqualTo("EXTEND_WINDOW");
        assertThat(AutoResolveGuardrails.allowedType("LINK_DUPLICATE")).isEqualTo("LINK_DUPLICATE");
        assertThat(AutoResolveGuardrails.allowedType("FLAG_DUPLICATE_REVERSAL: quarantine")).isEqualTo("LINK_DUPLICATE");
    }

    @Test
    void moneyMovingOrUnknownActionsAreNotSafe() {
        assertThat(AutoResolveGuardrails.isSafe("AUTO_ADJUST_FX: apply rate")).isFalse();
        assertThat(AutoResolveGuardrails.isSafe("REFUND_PAYMENT: x")).isFalse();
        assertThat(AutoResolveGuardrails.isSafe("RETRY_REFUND: x")).isFalse();
        assertThat(AutoResolveGuardrails.isSafe("DO_SOMETHING")).isFalse();
        assertThat(AutoResolveGuardrails.isSafe(null)).isFalse();
    }

    @Test
    void highScoreWithUnsafeActionRequiresApproval() {
        ResolutionSuggestionBuilder b = new ResolutionSuggestionBuilder();
        ResolutionSuggestion s = b.buildSuggestion(event(), List.of(match(0.99, "AUTO_ADJUST_FX: apply")));
        assertThat(s.getStatus()).isEqualTo("AUTO_CLASSIFIED");
        assertThat(s.isAutoApplied()).isFalse();
        assertThat(s.getSuggestedAction()).startsWith("APPROVAL_REQUIRED");
    }

    @Test
    void belowPerIssueThresholdIsNeverAutoApplied() {
        ResolutionSuggestionBuilder b = new ResolutionSuggestionBuilder();
        VectorMatchProjection m = match(0.93, "TRIGGER_GATEWAY_RETRY: x");
        when(m.getConfidenceThreshold()).thenReturn(0.97);
        assertThat(b.buildSuggestion(event(), List.of(m)).isAutoApplied()).isFalse();
    }

    @Test
    void dryRunKeepsStatusButDoesNotApply() {
        ResolutionSuggestionBuilder b = new ResolutionSuggestionBuilder();
        b.setAutoResolvePolicy(new AutoResolvePolicy() {
            @Override
            public boolean isAutoResolveAllowed(String t) {
                return true;
            }

            @Override
            public boolean isDryRun(String t) {
                return true;
            }
        });
        ResolutionSuggestion s = b.buildSuggestion(event(), List.of(match(0.97, "TRIGGER_GATEWAY_RETRY: x")));
        assertThat(s.getStatus()).isEqualTo("AUTO_RESOLVED");
        assertThat(s.isAutoApplied()).isFalse();
        assertThat(s.getReasoning()).startsWith("[DRY-RUN");
    }

    @Test
    void tenantPolicyDryRunDefaultsAndOverrides() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForList(anyString(), eq(String.class), eq("live"))).thenReturn(List.of("{\"autoResolveDryRun\":false}"));
        when(jdbc.queryForList(anyString(), eq(String.class), eq("unset"))).thenReturn(List.of("{}"));
        TenantAutoResolvePolicy p = new TenantAutoResolvePolicy(jdbc, true, true, java.time.Clock.systemUTC());
        assertThat(p.isDryRun("live")).isFalse();
        assertThat(p.isDryRun("unset")).isTrue();
        assertThat(p.isAutoResolveAllowed("unset")).isTrue();
    }

    @Test
    void auditorWritesAppliedOrDryRunEntry() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AutoResolveAuditor auditor = new AutoResolveAuditor(jdbc);
        ResolutionSuggestion s = new ResolutionSuggestion();
        s.setSuggestionId("sug-1");
        s.setTenantId("t");
        s.setTransactionId("tx-1");
        s.setAutoApplied(false);
        auditor.record(s);
        verify(jdbc).update(anyString(), eq("t"), eq("ai-worker"), eq(AutoResolveAuditor.DRY_RUN), eq("sug-1"), anyString());
    }
}
