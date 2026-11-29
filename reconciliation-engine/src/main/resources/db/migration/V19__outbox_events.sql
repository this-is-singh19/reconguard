-- G2.1: transactional outbox. A row is inserted in the same DB transaction as the state change that causes the
-- message (e.g. a leg moving to FAILED); the OutboxRelay publishes it to Kafka afterwards and sets published_at.
-- Delivery to Kafka is at-least-once; consumers are idempotent (inbox / DB idempotency, G1.4).
CREATE TABLE IF NOT EXISTS outbox_events (
    id           UUID         PRIMARY KEY,
    tenant_id    VARCHAR(64)  NOT NULL,
    topic        VARCHAR(255) NOT NULL,
    msg_key      VARCHAR(255) NOT NULL,
    event_type   VARCHAR(128) NOT NULL,
    payload      TEXT         NOT NULL,
    headers      TEXT,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP,
    published_at TIMESTAMPTZ,
    attempts     INTEGER      NOT NULL DEFAULT 0,
    last_error   TEXT
);

-- relay scan: oldest unpublished first
CREATE INDEX IF NOT EXISTS idx_outbox_unpublished ON outbox_events (created_at) WHERE published_at IS NULL;
CREATE INDEX IF NOT EXISTS idx_outbox_published_at ON outbox_events (published_at) WHERE published_at IS NOT NULL;

ALTER TABLE outbox_events ENABLE ROW LEVEL SECURITY;
ALTER TABLE outbox_events FORCE ROW LEVEL SECURITY;
DROP POLICY IF EXISTS tenant_isolation ON outbox_events;
CREATE POLICY tenant_isolation ON outbox_events
    USING (tenant_id = current_setting('app.tenant_id', true) OR current_setting('app.system_scope', true) = 'on')
    WITH CHECK (tenant_id = current_setting('app.tenant_id', true) OR current_setting('app.system_scope', true) = 'on');
