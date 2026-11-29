-- G4.3: operator feedback on AI suggestions. One current verdict per (tenant, suggestion); resubmitting replaces it.
-- verdict: ACCEPTED | REJECTED | CORRECTED (corrected_issue_id names the issue it should have been).
-- No row-level security: written by the engine API with an explicit tenant filter, read by the AI worker's
-- metrics/calibration jobs which do not bind a tenant (same as resolution_suggestions).
CREATE TABLE IF NOT EXISTS suggestion_feedback (
    id                  BIGSERIAL PRIMARY KEY,
    tenant_id           VARCHAR(64)  NOT NULL,
    suggestion_id       VARCHAR(64)  NOT NULL REFERENCES resolution_suggestions(suggestion_id) ON DELETE CASCADE,
    verdict             VARCHAR(16)  NOT NULL,
    corrected_issue_id  VARCHAR(64)  REFERENCES known_issues(issue_id),
    comment             TEXT,
    actor               VARCHAR(128) NOT NULL,
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_suggestion_feedback UNIQUE (tenant_id, suggestion_id),
    CONSTRAINT ck_suggestion_feedback_verdict CHECK (verdict IN ('ACCEPTED', 'REJECTED', 'CORRECTED'))
);

-- G4.3: cut-offs proposed by the calibration job. Proposals are never applied automatically.
CREATE TABLE IF NOT EXISTS threshold_proposals (
    id                  BIGSERIAL PRIMARY KEY,
    tenant_id           VARCHAR(64)  NOT NULL,
    tier                VARCHAR(32)  NOT NULL,
    current_threshold   NUMERIC(5,4) NOT NULL,
    proposed_threshold  NUMERIC(5,4) NOT NULL,
    observed_precision  NUMERIC(5,4) NOT NULL,
    sample_size         INTEGER      NOT NULL,
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_threshold_proposals_tenant ON threshold_proposals (tenant_id, created_at DESC);
