package io.reconguard.reconciliation.management;

import io.reconguard.reconciliation.management.dto.Dtos.KnownIssueRequest;
import io.reconguard.reconciliation.management.service.KnownIssueEmbedder;
import io.reconguard.reconciliation.management.service.KnownIssueService;
import io.reconguard.reconciliation.management.service.ManagementExceptions.ConflictException;
import io.reconguard.reconciliation.management.service.ManagementExceptions.EmbeddingUnavailableException;
import io.reconguard.reconciliation.management.service.ManagementExceptions.NotFoundException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class KnownIssueServiceTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final KnownIssueEmbedder embedder = mock(KnownIssueEmbedder.class);
    private final KnownIssueService service = new KnownIssueService(jdbc, embedder);

    private static KnownIssueRequest req(String id) {
        return new KnownIssueRequest(id, "Duplicate charge", "DUP", "Customer charged twice", "Refund one");
    }

    @Test
    @DisplayName("create computes the embedding from pattern name + description and stores it as a vector")
    @SuppressWarnings("unchecked")
    void createStoresEmbedding() {
        when(jdbc.queryForObject(anyString(), eq(Integer.class), eq("KI-1"))).thenReturn(0);
        when(embedder.embed("Duplicate charge. Customer charged twice")).thenReturn(new float[768]);
        io.reconguard.reconciliation.management.dto.Dtos.KnownIssueView stored =
                new io.reconguard.reconciliation.management.dto.Dtos.KnownIssueView("KI-1", "Duplicate charge", "DUP",
                        "Customer charged twice", "Refund one", true, null);
        when(jdbc.query(anyString(), any(RowMapper.class), eq("KI-1"))).thenReturn(List.of(stored));

        var result = service.create(req("KI-1"));

        assertThat(result.embedded()).isTrue();
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object> vec = ArgumentCaptor.forClass(Object.class);
        verify(jdbc).update(sql.capture(), eq("KI-1"), eq("Duplicate charge"), eq("DUP"), eq("Customer charged twice"),
                eq("Refund one"), vec.capture());
        assertThat(sql.getValue()).contains("CAST(? AS vector)");
        assertThat((String) vec.getValue()).startsWith("[0.0, 0.0").endsWith("]");
    }

    @Test
    @DisplayName("create rejects an existing id with a conflict and does not call the embedder")
    void createConflict() {
        when(jdbc.queryForObject(anyString(), eq(Integer.class), eq("KI-1"))).thenReturn(1);
        assertThatThrownBy(() -> service.create(req("KI-1"))).isInstanceOf(ConflictException.class);
        verify(embedder, never()).embed(anyString());
    }

    @Test
    @DisplayName("create fails (503 path) and stores nothing when the embedding has the wrong dimension")
    void createWrongDimension() {
        when(jdbc.queryForObject(anyString(), eq(Integer.class), eq("KI-1"))).thenReturn(0);
        when(embedder.embed(anyString())).thenReturn(new float[3]);
        assertThatThrownBy(() -> service.create(req("KI-1"))).isInstanceOf(EmbeddingUnavailableException.class);
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    @Test
    @DisplayName("create propagates embedder failure and stores nothing")
    void createEmbedderDown() {
        when(jdbc.queryForObject(anyString(), eq(Integer.class), anyString())).thenReturn(0);
        when(embedder.embed(anyString())).thenThrow(new EmbeddingUnavailableException("down", null));
        assertThatThrownBy(() -> service.create(req(null))).isInstanceOf(EmbeddingUnavailableException.class);
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    @Test
    @DisplayName("delete of a missing issue is not found")
    void deleteMissing() {
        when(jdbc.update(anyString(), eq("KI-404"))).thenReturn(0);
        assertThatThrownBy(() -> service.delete("KI-404")).isInstanceOf(NotFoundException.class);
    }
}
