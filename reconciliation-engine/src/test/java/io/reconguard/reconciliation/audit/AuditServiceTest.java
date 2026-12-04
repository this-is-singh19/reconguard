package io.reconguard.reconciliation.audit;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class AuditServiceTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final AuditService service = new AuditService(jdbc);

    @Test
    void recordInsertsRow() {
        service.record("t1", "alice", "DLQ_REDRIVE", "dead_letter_event", "42", "why");
        verify(jdbc).update(contains("INSERT INTO audit_log"), eq("t1"), eq("alice"), eq("DLQ_REDRIVE"),
                eq("dead_letter_event"), eq("42"), eq("why"));
    }

    @Test
    void missingTenantAndActorDefault() {
        service.record(null, " ", "X");
        verify(jdbc).update(contains("INSERT INTO audit_log"), eq("SYSTEM"), eq("unknown"), eq("X"), isNull(), isNull(), isNull());
    }

    @Test
    void blankActionRejected() {
        assertThatThrownBy(() -> service.record("t", "a", " ", null, null, null)).isInstanceOf(IllegalArgumentException.class);
        verify(jdbc, never()).update(any(String.class), any(Object[].class));
    }

    @Test
    void serviceExposesNoMutationApi() {
        for (var m : AuditService.class.getDeclaredMethods()) {
            assertThat(m.getName()).doesNotStartWith("update").doesNotStartWith("delete").doesNotStartWith("remove");
        }
    }

    @Test
    void migrationBlocksUpdateDeleteTruncate() throws Exception {
        String sql = Files.readString(Path.of("src/main/resources/db/migration/V27__audit_log.sql"));
        assertThat(sql).contains("BEFORE UPDATE OR DELETE ON audit_log").contains("BEFORE TRUNCATE ON audit_log");
    }
}
