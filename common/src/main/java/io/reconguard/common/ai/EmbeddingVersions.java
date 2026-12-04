package io.reconguard.common.ai;

/** G4.6: embedding text template versions shared by the AI worker (writer) and the engine (discovery/approval). */
public final class EmbeddingVersions {

    /** reconciliation_failures.context_version written by the AI worker's FailureContextBuilder. */
    public static final int FAILURE_CONTEXT_VERSION = 2;
    /** known_issues.context_version for {@link KnownIssueText#embeddingText}. */
    public static final int KNOWN_ISSUE_TEXT_VERSION = 1;
    /** Dimension of known_issues.embedding / reconciliation_failures.context_embedding. */
    public static final int EMBEDDING_DIMENSION = 768;

    private EmbeddingVersions() {
    }
}
