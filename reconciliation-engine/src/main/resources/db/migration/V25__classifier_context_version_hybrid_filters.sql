-- G4.1: every suggestion records which stage of the classification chain produced it (RULE | VECTOR | LLM).
ALTER TABLE resolution_suggestions ADD COLUMN IF NOT EXISTS classifier VARCHAR(16) NOT NULL DEFAULT 'VECTOR';

-- G4.1: hybrid search. A known issue may be pinned to a gateway and/or error code; the vector search then only
-- considers issues that are unpinned or pinned to the failing transaction's gateway / error code.
ALTER TABLE known_issues ADD COLUMN IF NOT EXISTS gateway VARCHAR(64);
ALTER TABLE known_issues ADD COLUMN IF NOT EXISTS error_code VARCHAR(64);

-- G4.2: version of the text template an embedding was computed from. known_issues rows whose version differs
-- from the application's current KnownIssueEmbeddingBootstrap.TEXT_VERSION are re-embedded at startup;
-- failure embeddings keep the FailureContextBuilder.CONTEXT_VERSION they were built with (NULL = version 1).
ALTER TABLE known_issues ADD COLUMN IF NOT EXISTS context_version INTEGER NOT NULL DEFAULT 1;
ALTER TABLE reconciliation_failures ADD COLUMN IF NOT EXISTS context_version INTEGER;
