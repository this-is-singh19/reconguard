-- G2.6: monthly range partitioning of reconciliation_failures by created_at.
-- Not applied to transactions: its global primary key and the cascading foreign keys from pending_legs and
-- resolution_suggestions cannot survive partitioning without a key redesign (ADR 0033).
--
-- Consequences of partitioning (the partition key must be part of every unique index):
--   * primary key is (id, created_at); the per-transaction uniqueness is (tenant_id, transaction_id, created_at), so the
--     "one failure row per transaction" rule is enforced by the application (sweeper checks before insert), not the DB;
--   * resolution_suggestions.failure_id keeps its value but loses the foreign key (it was ON DELETE SET NULL).
-- Needs the application user to own the table. Run time is proportional to the table size (it copies the rows).

CREATE OR REPLACE FUNCTION ensure_monthly_partitions(parent regclass, months_back integer, months_ahead integer)
RETURNS integer LANGUAGE plpgsql AS $$
DECLARE
    base    text := parent::text;
    m       date;
    part    text;
    created integer := 0;
BEGIN
    FOR i IN -months_back..months_ahead LOOP
        m := (date_trunc('month', now() AT TIME ZONE 'UTC') + make_interval(months => i))::date;
        part := base || '_p' || to_char(m, 'YYYYMM');
        IF to_regclass(part) IS NULL THEN
            EXECUTE format('CREATE TABLE %I PARTITION OF %s FOR VALUES FROM (%L) TO (%L)',
                           part, base, m::text || ' 00:00:00+00', (m + interval '1 month')::date::text || ' 00:00:00+00');
            created := created + 1;
        END IF;
    END LOOP;
    RETURN created;
END
$$;

ALTER TABLE reconciliation_failures RENAME TO reconciliation_failures_old;
ALTER TABLE reconciliation_failures_old RENAME CONSTRAINT reconciliation_failures_pkey TO reconciliation_failures_old_pkey;
DROP INDEX IF EXISTS idx_failures_unresolved;
DROP INDEX IF EXISTS uq_failures_tenant_tx;
DROP INDEX IF EXISTS idx_failures_tenant_order;
DROP INDEX IF EXISTS idx_reconciliation_failures_embedding;

CREATE TABLE reconciliation_failures (
    id                  UUID         NOT NULL,
    tenant_id           VARCHAR(64)  NOT NULL REFERENCES tenants(tenant_id),
    order_id            VARCHAR(64)  NOT NULL,
    failure_reason      VARCHAR(255) NOT NULL,
    raw_payload_context TEXT         NOT NULL,
    resolved            BOOLEAN      NOT NULL DEFAULT FALSE,
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP,
    transaction_id      VARCHAR(64),
    context_embedding   vector(768),
    PRIMARY KEY (id, created_at)
) PARTITION BY RANGE (created_at);

CREATE TABLE reconciliation_failures_default PARTITION OF reconciliation_failures DEFAULT;

-- partitions from the month of the oldest row up to three months ahead
DO $$
DECLARE
    first_month date;
    back        integer;
BEGIN
    SELECT date_trunc('month', COALESCE(min(created_at), now()) AT TIME ZONE 'UTC')::date
      INTO first_month FROM reconciliation_failures_old;
    back := ((date_part('year', now() AT TIME ZONE 'UTC') - date_part('year', first_month)) * 12
             + date_part('month', now() AT TIME ZONE 'UTC') - date_part('month', first_month))::integer;
    PERFORM ensure_monthly_partitions('reconciliation_failures'::regclass, back, 3);
END
$$;

INSERT INTO reconciliation_failures
    (id, tenant_id, order_id, failure_reason, raw_payload_context, resolved, created_at, transaction_id, context_embedding)
SELECT id, tenant_id, order_id, failure_reason, raw_payload_context, resolved, created_at, transaction_id, context_embedding
FROM reconciliation_failures_old;

-- CASCADE removes only the resolution_suggestions.failure_id foreign key
DROP TABLE reconciliation_failures_old CASCADE;

CREATE INDEX idx_failures_unresolved ON reconciliation_failures (tenant_id) WHERE resolved = FALSE;
CREATE INDEX idx_failures_tenant_order ON reconciliation_failures (tenant_id, order_id);
CREATE UNIQUE INDEX uq_failures_tenant_tx ON reconciliation_failures (tenant_id, transaction_id, created_at);
CREATE INDEX idx_reconciliation_failures_embedding ON reconciliation_failures
    USING hnsw (context_embedding vector_cosine_ops) WITH (m = 16, ef_construction = 64);
