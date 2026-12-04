-- G4.6: recurring-failure discovery. A periodic job clusters NEEDS_REVIEW failure embeddings and proposes new
-- known_issues here; an admin approves (creates the known_issue) or rejects.
CREATE TABLE IF NOT EXISTS failure_pattern_proposals (
    id                 BIGSERIAL PRIMARY KEY,
    tenant_id          VARCHAR(64)  NOT NULL,
    status             VARCHAR(16)  NOT NULL DEFAULT 'PENDING',  -- PENDING, APPROVED, REJECTED
    pattern_name       VARCHAR(128) NOT NULL,
    description        TEXT         NOT NULL,
    cluster_size       INTEGER      NOT NULL,
    sample_failure_ids TEXT         NOT NULL,
    centroid           vector(768)  NOT NULL,
    context_version    INTEGER      NOT NULL,
    created_at         TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP,
    decided_at         TIMESTAMPTZ,
    decided_by         VARCHAR(128),
    known_issue_id     VARCHAR(64)  REFERENCES known_issues(issue_id) ON DELETE SET NULL
);

CREATE INDEX IF NOT EXISTS idx_fpp_tenant_status ON failure_pattern_proposals (tenant_id, status, created_at DESC);
