package io.reconguard.reconciliation.discovery;

import io.reconguard.reconciliation.audit.AuditService;
import io.reconguard.reconciliation.discovery.FailureDiscoveryService.ApproveRequest;
import io.reconguard.reconciliation.discovery.FailureDiscoveryService.Proposal;
import io.reconguard.reconciliation.management.service.KnownIssueEmbedder;
import io.reconguard.reconciliation.management.service.ManagementExceptions.ConflictException;
import io.reconguard.reconciliation.management.service.ManagementExceptions.EmbeddingUnavailableException;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Duration;
import java.util.ArrayList;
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

class FailureDiscoveryTest {

    private static float[] v(float x, float y) {
        float[] a = new float[768];
        a[0] = x;
        a[1] = y;
        return a;
    }

    @Test
    void clustersDenseGroupsAndDropsNoise() {
        List<float[]> vs = new ArrayList<>();
        for (int i = 0; i < 5; i++) vs.add(v(1, 0.01f * i));      // group A
        for (int i = 0; i < 4; i++) vs.add(v(0.01f * i, 1));      // group B
        vs.add(v(-1, -1));                                         // noise
        var clusters = CosineClusterer.cluster(vs, 0.95, 3);
        assertThat(clusters).hasSize(2);
        assertThat(clusters.get(0)).containsExactly(0, 1, 2, 3, 4);
        assertThat(clusters.get(1)).containsExactly(5, 6, 7, 8);
    }

    @Test
    void tooSmallGroupIsNotACluster() {
        List<float[]> vs = List.of(v(1, 0), v(1, 0.01f));
        assertThat(CosineClusterer.cluster(vs, 0.95, 3)).isEmpty();
    }

    @Test
    void centroidAndRepresentative() {
        List<float[]> vs = List.of(v(1, 0), v(0, 1), v(1, 1));
        float[] c = CosineClusterer.centroid(vs, List.of(0, 1, 2));
        assertThat(CosineClusterer.representative(vs, List.of(0, 1, 2), c)).isEqualTo(2);
    }

    @Test
    void parsesPgvectorText() {
        assertThat(FailureDiscoveryService.parseVector("[0.5,-1,2e-1]")).containsExactly(0.5f, -1f, 0.2f);
    }

    // ---- approve / reject ----

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final KnownIssueEmbedder embedder = mock(KnownIssueEmbedder.class);
    private final AuditService audit = mock(AuditService.class);
    private final FailureDiscoveryService service = new FailureDiscoveryService(jdbc,
            mock(PlatformTransactionManager.class), embedder, audit, true, Duration.ofDays(7), 0.85, 5, 100, 0.95);

    @SuppressWarnings("unchecked")
    private void proposalStatus(String status) {
        Proposal p = new Proposal(9, status, "Name", "Desc", 6, "a,b", null, null, null, null);
        when(jdbc.query(anyString(), any(RowMapper.class), eq("t1"), eq(9L))).thenReturn(List.of(p));
    }

    private static ApproveRequest req() {
        return new ApproveRequest(null, null, "DUP", "Refund");
    }

    @Test
    void approveCreatesTenantScopedKnownIssueAndAudits() {
        proposalStatus("PENDING");
        when(embedder.embed("Name. Desc")).thenReturn(new float[768]);

        service.approve("t1", 9, "admin", req());

        verify(jdbc).update(org.mockito.ArgumentMatchers.contains("INSERT INTO known_issues"), any(Object[].class));
        verify(audit).record(eq("t1"), eq("admin"), eq("FAILURE_PATTERN_APPROVED"), eq("failure_pattern_proposal"),
                eq("9"), anyString());
    }

    @Test
    void approveRejectsWrongEmbeddingDimension() {
        proposalStatus("PENDING");
        when(embedder.embed(anyString())).thenReturn(new float[10]);
        assertThatThrownBy(() -> service.approve("t1", 9, "admin", req()))
                .isInstanceOf(EmbeddingUnavailableException.class);
        verify(jdbc, never()).update(org.mockito.ArgumentMatchers.contains("INSERT INTO known_issues"), any(Object[].class));
        verify(audit, never()).record(anyString(), anyString(), anyString(), any(), any(), any());
    }

    @Test
    void approveAlreadyDecidedConflicts() {
        proposalStatus("REJECTED");
        assertThatThrownBy(() -> service.approve("t1", 9, "admin", req())).isInstanceOf(ConflictException.class);
    }

    @Test
    void approveRequiresCategoryAndAction() {
        proposalStatus("PENDING");
        assertThatThrownBy(() -> service.approve("t1", 9, "admin", new ApproveRequest(null, null, null, null)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectAudits() {
        proposalStatus("PENDING");
        service.reject("t1", 9, "admin");
        verify(audit).record("t1", "admin", "FAILURE_PATTERN_REJECTED", "failure_pattern_proposal", "9", null);
    }
}
