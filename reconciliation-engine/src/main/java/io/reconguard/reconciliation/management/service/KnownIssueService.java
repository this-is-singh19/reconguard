package io.reconguard.reconciliation.management.service;

import io.reconguard.ai.bootstrap.KnownIssueEmbeddingBootstrap;
import io.reconguard.reconciliation.management.dto.Dtos.KnownIssueRequest;
import io.reconguard.reconciliation.management.dto.Dtos.KnownIssueView;
import io.reconguard.reconciliation.management.service.ManagementExceptions.ConflictException;
import io.reconguard.reconciliation.management.service.ManagementExceptions.EmbeddingUnavailableException;
import io.reconguard.reconciliation.management.service.ManagementExceptions.NotFoundException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/** D2: known-issue CRUD. Creating one computes and stores its embedding with the same text the AI worker uses. */
@Service
public class KnownIssueService {

    static final int EMBEDDING_DIMENSION = 768;

    private static final String SELECT =
            "SELECT issue_id, pattern_name, category, description, recommended_action, "
                    + "(embedding IS NOT NULL) AS embedded, created_at FROM known_issues";

    private final JdbcTemplate jdbc;
    private final KnownIssueEmbedder embedder;

    public KnownIssueService(JdbcTemplate jdbc, KnownIssueEmbedder embedder) {
        this.jdbc = jdbc;
        this.embedder = embedder;
    }

    public List<KnownIssueView> list() {
        return jdbc.query(SELECT + " ORDER BY issue_id", (rs, i) -> view(rs));
    }

    public KnownIssueView get(String id) {
        List<KnownIssueView> rows = jdbc.query(SELECT + " WHERE issue_id = ?", (rs, i) -> view(rs), id);
        if (rows.isEmpty()) {
            throw new NotFoundException("Known issue " + id + " not found");
        }
        return rows.get(0);
    }

    public KnownIssueView create(KnownIssueRequest req) {
        String id = (req.issueId() == null || req.issueId().isBlank())
                ? "KI-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase()
                : req.issueId();
        Integer existing = jdbc.queryForObject("SELECT COUNT(*) FROM known_issues WHERE issue_id = ?", Integer.class, id);
        if (existing != null && existing > 0) {
            throw new ConflictException("Known issue " + id + " already exists");
        }

        float[] vector = embedder.embed(KnownIssueEmbeddingBootstrap.embeddingText(req.patternName(), req.description()));
        if (vector == null || vector.length != EMBEDDING_DIMENSION) {
            throw new EmbeddingUnavailableException("Embedding model returned "
                    + (vector == null ? 0 : vector.length) + " dimensions, expected " + EMBEDDING_DIMENSION, null);
        }

        try {
            jdbc.update("INSERT INTO known_issues (issue_id, pattern_name, category, description, recommended_action, embedding) "
                            + "VALUES (?, ?, ?, ?, ?, CAST(? AS vector))",
                    id, req.patternName(), req.category(), req.description(), req.recommendedAction(),
                    Arrays.toString(vector));
        } catch (DataIntegrityViolationException e) {
            throw new ConflictException("Known issue " + id + " already exists");
        }
        return get(id);
    }

    public void delete(String id) {
        int rows;
        try {
            rows = jdbc.update("DELETE FROM known_issues WHERE issue_id = ?", id);
        } catch (DataIntegrityViolationException e) {
            throw new ConflictException("Known issue " + id + " is referenced by resolution suggestions");
        }
        if (rows == 0) {
            throw new NotFoundException("Known issue " + id + " not found");
        }
    }

    private static KnownIssueView view(ResultSet rs) throws SQLException {
        Timestamp created = rs.getTimestamp("created_at");
        return new KnownIssueView(rs.getString("issue_id"), rs.getString("pattern_name"), rs.getString("category"),
                rs.getString("description"), rs.getString("recommended_action"), rs.getBoolean("embedded"),
                created == null ? null : created.toInstant());
    }
}
