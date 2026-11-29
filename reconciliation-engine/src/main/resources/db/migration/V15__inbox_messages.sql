-- G1.4: authoritative duplicate check. A row is inserted in the same DB transaction as the leg it caused, so
-- "message seen" and "message effect persisted" commit or roll back together. Redis SETNX stays as a fast path.
CREATE TABLE IF NOT EXISTS inbox_messages (
    tenant_id    VARCHAR(64)  NOT NULL REFERENCES tenants(tenant_id),
    message_id   VARCHAR(255) NOT NULL,
    processed_at TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (tenant_id, message_id)
);

CREATE INDEX IF NOT EXISTS idx_inbox_processed_at ON inbox_messages (processed_at);
