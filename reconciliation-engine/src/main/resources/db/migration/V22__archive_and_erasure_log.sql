-- G2.6: data lifecycle. Rows past retention are copied here as JSON (schema-independent, so later column changes do not
-- break archiving) before they are deleted from the hot tables. Erasure requests are logged without the subject.
CREATE TABLE IF NOT EXISTS archived_records (
    id           BIGSERIAL    PRIMARY KEY,
    source_table VARCHAR(64)  NOT NULL,
    tenant_id    VARCHAR(64)  NOT NULL,
    record_id    VARCHAR(128) NOT NULL,
    payload      JSONB        NOT NULL,
    archived_at  TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_archived_tenant_source ON archived_records (tenant_id, source_table, record_id);
CREATE INDEX IF NOT EXISTS idx_archived_at ON archived_records (archived_at);

ALTER TABLE archived_records ENABLE ROW LEVEL SECURITY;
ALTER TABLE archived_records FORCE ROW LEVEL SECURITY;
DROP POLICY IF EXISTS tenant_isolation ON archived_records;
CREATE POLICY tenant_isolation ON archived_records
    USING (tenant_id = current_setting('app.tenant_id', true) OR current_setting('app.system_scope', true) = 'on')
    WITH CHECK (tenant_id = current_setting('app.tenant_id', true) OR current_setting('app.system_scope', true) = 'on');

-- One row per erasure request. The subject (order id / correlation key) is deliberately NOT stored.
CREATE TABLE IF NOT EXISTS erasure_log (
    id            BIGSERIAL    PRIMARY KEY,
    tenant_id     VARCHAR(64)  NOT NULL,
    rows_affected INTEGER      NOT NULL,
    requested_at  TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP
);
