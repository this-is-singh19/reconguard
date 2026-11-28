package io.reconguard.reconciliation.management.service;

/**
 * Computes the embedding stored with a new known issue (D2). The engine excludes the AI worker's packages from its
 * scan (and builds no Spring AI model), so it has its own thin client instead of {@code EmbeddingService}.
 */
public interface KnownIssueEmbedder {

    /** Must return the vector for the text, with the dimension of {@code known_issues.embedding} (768). */
    float[] embed(String text);
}
