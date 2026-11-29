package io.reconguard.reconciliation.management;

import io.reconguard.reconciliation.management.service.ManagementExceptions.NotFoundException;
import io.reconguard.reconciliation.management.service.SuggestionFeedbackService;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SuggestionFeedbackServiceTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final SuggestionFeedbackService service = new SuggestionFeedbackService(jdbc);

    private void suggestionExists(int count) {
        when(jdbc.queryForObject(contains("FROM resolution_suggestions"), eq(Integer.class), any(), any())).thenReturn(count);
    }

    @Test
    void acceptedFeedbackIsUpsertedForTheCallersTenant() {
        suggestionExists(1);
        service.submit("t1", "sug-1", "accepted", null, "ok", "alice");
        verify(jdbc).update(contains("ON CONFLICT"), eq("t1"), eq("sug-1"), eq("ACCEPTED"), isNull(), eq("ok"), eq("alice"));
    }

    @Test
    void unknownOrForeignSuggestionIsNotFound() {
        suggestionExists(0);
        assertThatThrownBy(() -> service.submit("t1", "sug-x", "ACCEPTED", null, null, "a"))
                .isInstanceOf(NotFoundException.class);
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    @Test
    void verdictAndCorrectionRulesAreValidated() {
        assertThatThrownBy(() -> service.submit("t1", "s", "MAYBE", null, null, "a")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.submit("t1", "s", "CORRECTED", null, null, "a")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.submit("t1", "s", "REJECTED", "ISSUE-001", null, "a")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void correctedNeedsAnIssueVisibleToTheTenant() {
        suggestionExists(1);
        when(jdbc.queryForObject(contains("FROM known_issues"), eq(Integer.class), any(), any())).thenReturn(0);
        assertThatThrownBy(() -> service.submit("t1", "s", "CORRECTED", "NOPE", null, "a"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("NOPE");
    }
}
