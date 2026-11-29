-- G3.3: failures that could not be embedded (circuit open, timeout, bulkhead full) are parked here and re-classified
-- by the AI worker's ReclassificationJob once the embedding provider recovers.
-- G3.4: dead_letter_events becomes administrable (re-drive / discard) and keeps the payload so a record can be
-- republished without the original topic.
--
-- No row-level security here: written by the AI worker, which does not bind a tenant (same as resolution_suggestions).

CREATE TABLE IF NOT EXISTS reclassification_queue (
    id              BIGSERIAL PRIMARY KEY,
    tenant_id       VARCHAR(64)  NOT NULL,
    transaction_id  VARCHAR(64)  NOT NULL,
    payload         TEXT         NOT NULL,
    reason          VARCHAR(64)  NOT NULL,
    status          VARCHAR(16)  NOT NULL DEFAULT 'PENDING',
    attempts        INTEGER      NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_reclassification_tx UNIQUE (tenant_id, transaction_id)
);

CREATE INDEX IF NOT EXISTS idx_reclassification_due ON reclassification_queue (status, next_attempt_at);

ALTER TABLE dead_letter_events ADD COLUMN IF NOT EXISTS payload TEXT;
ALTER TABLE dead_letter_events ADD COLUMN IF NOT EXISTS message_key VARCHAR(255);
ALTER TABLE dead_letter_events ADD COLUMN IF NOT EXISTS stack_summary TEXT;
ALTER TABLE dead_letter_events ADD COLUMN IF NOT EXISTS status VARCHAR(16) NOT NULL DEFAULT 'DEAD';
ALTER TABLE dead_letter_events ADD COLUMN IF NOT EXISTS resolved_at TIMESTAMPTZ;
ALTER TABLE dead_letter_events ADD COLUMN IF NOT EXISTS resolved_by VARCHAR(128);

CREATE INDEX IF NOT EXISTS idx_dead_letter_status ON dead_letter_events (tenant_id, status);
