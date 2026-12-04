package io.reconguard.reconciliation.discovery;

import io.reconguard.common.ai.EmbeddingVersions;
import io.reconguard.common.ai.KnownIssueText;
import io.reconguard.reconciliation.audit.AuditService;
import io.reconguard.reconciliation.management.service.KnownIssueEmbedder;
import io.reconguard.reconciliation.management.service.ManagementExceptions.ConflictException;
import io.reconguard.reconciliation.management.service.ManagementExceptions.EmbeddingUnavailableException;
import io.reconguard.reconciliation.management.service.ManagementExceptions.NotFoundException;
import io.reconguard.reconciliation.tenant.SystemScope;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * G4.6: recurring-failure discovery. Periodically clusters (DBSCAN, cosine) the context embeddings of recent failures
 * whose suggestion is NEEDS_REVIEW, per tenant, and stores each new cluster as a PENDING proposal. An admin approves
 * (creates a tenant-scoped known_issue, embedded with the shared {@link KnownIssueText} at the current text version)
 * or rejects. Only failures embedded with the current failure context version are clustered. Disabled by default.
 */
@Slf4j
@Service
public class FailureDiscoveryService {

    public record Proposal(long id, String status, String patternName, String description, int clusterSize,
                           String sampleFailureIds, Instant createdAt, Instant decidedAt, String decidedBy,
                           String knownIssueId) {
    }

    public record ApproveRequest(String patternName, String description, String category, String recommendedAction) {
    }

    private record FailureRow(String id, String reason, String context, float[] embedding) {
    }

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final KnownIssueEmbedder embedder;
    private final AuditService audit;
    private final boolean enabled;
    private final Duration lookback;
    private final double minSimilarity;
    private final int minClusterSize;
    private final int maxFailures;
    private final double dedupeSimilarity;

    public FailureDiscoveryService(JdbcTemplate jdbc, PlatformTransactionManager txm, KnownIssueEmbedder embedder,
                                   AuditService audit,
                                   @Value("${reconguard.discovery.enabled:false}") boolean enabled,
                                   @Value("${reconguard.discovery.lookback:7d}") Duration lookback,
                                   @Value("${reconguard.discovery.min-similarity:0.85}") double minSimilarity,
                                   @Value("${reconguard.discovery.min-cluster-size:5}") int minClusterSize,
                                   @Value("${reconguard.discovery.max-failures:2000}") int maxFailures,
                                   @Value("${reconguard.discovery.dedupe-similarity:0.95}") double dedupeSimilarity) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(txm);
        this.embedder = embedder;
        this.audit = audit;
        this.enabled = enabled;
        this.lookback = lookback;
        this.minSimilarity = minSimilarity;
        this.minClusterSize = minClusterSize;
        this.maxFailures = maxFailures;
        this.dedupeSimilarity = dedupeSimilarity;
    }

    @Scheduled(cron = "${reconguard.discovery.cron:0 30 2 * * *}")
    public void scheduledRun() {
        if (!enabled) {
            return;
        }
        try {
            discover(Instant.now());
        } catch (RuntimeException e) {
            log.error("Failure discovery run failed; will retry on next schedule", e);
        }
    }

    /** Clusters recent NEEDS_REVIEW failures per tenant; returns how many new proposals were created. */
    public int discover(Instant now) {
        Map<String, List<FailureRow>> byTenant = new LinkedHashMap<>();
        SystemScope.run(() -> tx.executeWithoutResult(s -> jdbc.query(
                "SELECT f.id, f.tenant_id, f.failure_reason, f.raw_payload_context, f.context_embedding::text AS emb "
                        + "FROM reconciliation_failures f JOIN resolution_suggestions r ON r.failure_id = f.id "
                        + "WHERE r.status = 'NEEDS_REVIEW' AND f.context_embedding IS NOT NULL "
                        + "AND f.context_version = ? AND f.created_at >= ? ORDER BY f.created_at DESC LIMIT ?",
                rs -> {
                    byTenant.computeIfAbsent(rs.getString("tenant_id"), k -> new ArrayList<>())
                            .add(new FailureRow(rs.getString("id"), rs.getString("failure_reason"),
                                    rs.getString("raw_payload_context"), parseVector(rs.getString("emb"))));
                },
                EmbeddingVersions.FAILURE_CONTEXT_VERSION, Timestamp.from(now.minus(lookback)), maxFailures)));
        int created = 0;
        for (var e : byTenant.entrySet()) {
            created += proposeForTenant(e.getKey(), e.getValue());
        }
        log.info("Failure discovery: {} new proposals from {} tenants", created, byTenant.size());
        return created;
    }

    private int proposeForTenant(String tenant, List<FailureRow> rows) {
        List<float[]> vectors = rows.stream().map(FailureRow::embedding).toList();
        List<float[]> pending = jdbc.query(
                "SELECT centroid::text AS c FROM failure_pattern_proposals WHERE tenant_id = ? AND status = 'PENDING'",
                (rs, i) -> parseVector(rs.getString("c")), tenant);
        int created = 0;
        for (List<Integer> members : CosineClusterer.cluster(vectors, minSimilarity, minClusterSize)) {
            float[] centroid = CosineClusterer.centroid(vectors, members);
            boolean duplicate = pending.stream().anyMatch(p -> CosineClusterer.cosine(p, centroid) >= dedupeSimilarity);
            if (duplicate) {
                continue;
            }
            FailureRow rep = rows.get(CosineClusterer.representative(vectors, members, centroid));
            String ids = String.join(",", members.stream().limit(20).map(m -> rows.get(m).id()).toList());
            jdbc.update("INSERT INTO failure_pattern_proposals (tenant_id, pattern_name, description, cluster_size, "
                            + "sample_failure_ids, centroid, context_version) VALUES (?, ?, ?, ?, ?, CAST(? AS vector), ?)",
                    tenant, truncate(rep.reason(), 128), truncate(rep.context(), 2000), members.size(), ids,
                    Arrays.toString(centroid), EmbeddingVersions.FAILURE_CONTEXT_VERSION);
            pending.add(centroid);
            created++;
        }
        return created;
    }

    public List<Proposal> list(String tenant, String status) {
        String sql = "SELECT id, status, pattern_name, description, cluster_size, sample_failure_ids, created_at, "
                + "decided_at, decided_by, known_issue_id FROM failure_pattern_proposals WHERE tenant_id = ?"
                + (status == null || status.isBlank() ? "" : " AND status = ?") + " ORDER BY id DESC LIMIT 200";
        Object[] args = status == null || status.isBlank() ? new Object[]{tenant} : new Object[]{tenant, status.toUpperCase()};
        return jdbc.query(sql, PROPOSAL, args);
    }

    private static final org.springframework.jdbc.core.RowMapper<Proposal> PROPOSAL = (rs, i) -> new Proposal(
            rs.getLong("id"), rs.getString("status"), rs.getString("pattern_name"), rs.getString("description"),
            rs.getInt("cluster_size"), rs.getString("sample_failure_ids"), instant(rs.getTimestamp("created_at")),
            instant(rs.getTimestamp("decided_at")), rs.getString("decided_by"), rs.getString("known_issue_id"));

    /** Approves a PENDING proposal: embeds name+description, creates a tenant-scoped known_issue, audits. */
    public Proposal approve(String tenant, long id, String actor, ApproveRequest req) {
        return tx.execute(s -> {
            Proposal p = pendingOrThrow(tenant, id);
            String name = req != null && notBlank(req.patternName()) ? req.patternName() : p.patternName();
            String desc = req != null && notBlank(req.description()) ? req.description() : p.description();
            if (req == null || !notBlank(req.category()) || !notBlank(req.recommendedAction())) {
                throw new IllegalArgumentException("category and recommendedAction are required to approve");
            }
            float[] vector = embedder.embed(KnownIssueText.embeddingText(name, desc));
            if (vector == null || vector.length != EmbeddingVersions.EMBEDDING_DIMENSION) {
                throw new EmbeddingUnavailableException("Embedding model returned "
                        + (vector == null ? 0 : vector.length) + " dimensions, expected "
                        + EmbeddingVersions.EMBEDDING_DIMENSION, null);
            }
            String issueId = "KI-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
            jdbc.update("INSERT INTO known_issues (issue_id, pattern_name, category, description, recommended_action, "
                            + "embedding, tenant_id, context_version) VALUES (?, ?, ?, ?, ?, CAST(? AS vector), ?, ?)",
                    issueId, truncate(name, 128), req.category(), desc, req.recommendedAction(),
                    Arrays.toString(vector), tenant, EmbeddingVersions.KNOWN_ISSUE_TEXT_VERSION);
            decide(id, "APPROVED", actor, issueId);
            audit.record(tenant, actor, "FAILURE_PATTERN_APPROVED", "failure_pattern_proposal", String.valueOf(id),
                    "known_issue=" + issueId);
            return find(tenant, id);
        });
    }

    public Proposal reject(String tenant, long id, String actor) {
        return tx.execute(s -> {
            pendingOrThrow(tenant, id);
            decide(id, "REJECTED", actor, null);
            audit.record(tenant, actor, "FAILURE_PATTERN_REJECTED", "failure_pattern_proposal", String.valueOf(id), null);
            return find(tenant, id);
        });
    }

    private void decide(long id, String status, String actor, String issueId) {
        jdbc.update("UPDATE failure_pattern_proposals SET status = ?, decided_at = CURRENT_TIMESTAMP, decided_by = ?, "
                + "known_issue_id = ? WHERE id = ?", status, actor, issueId, id);
    }

    private Proposal pendingOrThrow(String tenant, long id) {
        Proposal p = find(tenant, id);
        if (!"PENDING".equals(p.status())) {
            throw new ConflictException("Proposal " + id + " is already " + p.status());
        }
        return p;
    }

    private Proposal find(String tenant, long id) {
        return jdbc.query("SELECT id, status, pattern_name, description, cluster_size, sample_failure_ids, created_at, "
                        + "decided_at, decided_by, known_issue_id FROM failure_pattern_proposals "
                        + "WHERE tenant_id = ? AND id = ?", PROPOSAL, tenant, id).stream().findFirst()
                .orElseThrow(() -> new NotFoundException("Proposal " + id + " not found"));
    }

    static float[] parseVector(String text) {
        String t = text.trim();
        if (t.startsWith("[")) {
            t = t.substring(1, t.length() - 1);
        }
        if (t.isBlank()) {
            return new float[0];
        }
        String[] parts = t.split(",");
        float[] v = new float[parts.length];
        for (int i = 0; i < parts.length; i++) {
            v[i] = Float.parseFloat(parts[i].trim());
        }
        return v;
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }

    private static String truncate(String s, int max) {
        return s == null ? "" : s.length() > max ? s.substring(0, max) : s;
    }

    private static Instant instant(Timestamp t) {
        return t == null ? null : t.toInstant();
    }
}
