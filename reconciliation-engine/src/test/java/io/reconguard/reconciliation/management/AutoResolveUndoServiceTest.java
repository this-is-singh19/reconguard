package io.reconguard.reconciliation.management;

import io.reconguard.reconciliation.audit.AuditService;
import io.reconguard.reconciliation.management.service.AutoResolveUndoService;
import io.reconguard.reconciliation.management.service.ManagementExceptions.ConflictException;
import io.reconguard.reconciliation.management.service.ManagementExceptions.NotFoundException;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AutoResolveUndoServiceTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final AuditService audit = mock(AuditService.class);
    private final AutoResolveUndoService svc = new AutoResolveUndoService(jdbc, audit);

    @SuppressWarnings("unchecked")
    private void rows(List<Object[]> r) {
        when(jdbc.query(anyString(), any(RowMapper.class), eq("sug-1"), eq("t1"))).thenReturn((List) r);
    }

    @Test
    void undoReopensFailureDowngradesSuggestionAndAudits() {
        UUID fid = UUID.randomUUID();
        rows(List.<Object[]>of(new Object[]{true, fid}));
        svc.undo("t1", "sug-1", "alice", "wrong");
        verify(jdbc).update(anyString(), eq(fid), eq("t1"));
        verify(jdbc).update(anyString(), eq("sug-1"), eq("t1"));
        verify(audit).record("t1", "alice", "AUTO_RESOLVE_UNDONE", "resolution_suggestion", "sug-1", "wrong");
    }

    @Test
    void unknownSuggestionIsNotFoundAndNotAutoAppliedIsConflict() {
        rows(List.of());
        assertThatThrownBy(() -> svc.undo("t1", "sug-1", "a", null)).isInstanceOf(NotFoundException.class);
        rows(List.<Object[]>of(new Object[]{false, null}));
        assertThatThrownBy(() -> svc.undo("t1", "sug-1", "a", null)).isInstanceOf(ConflictException.class);
        verify(audit, never()).record(any(), any(), any(), any(), any(), any());
    }
}
