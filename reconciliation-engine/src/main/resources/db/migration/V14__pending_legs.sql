-- G1.3: durable in-flight leg state. Postgres is the source of truth for legs waiting for a counterpart;
-- the Redis window buffer is only a read cache. Rows are deleted when the leg is matched or expires.
-- Deviation from the task text: uniqueness is per transaction, not (tenant, correlation_key, leg_type), because
-- 1:N / N:1 matching (G1.6) needs several pending legs of one type per correlation key (ADR 0022).
CREATE TABLE IF NOT EXISTS pending_legs (
    transaction_id  VARCHAR(64)    PRIMARY KEY,
    tenant_id       VARCHAR(64)    NOT NULL REFERENCES tenants(tenant_id),
    correlation_key VARCHAR(128)   NOT NULL,
    leg_type        VARCHAR(32)    NOT NULL,
    amount          NUMERIC(18, 4) NOT NULL,
    currency        VARCHAR(3)     NOT NULL,
    event_timestamp TIMESTAMPTZ    NOT NULL,
    expires_at      TIMESTAMPTZ    NOT NULL,
    created_at      TIMESTAMPTZ    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_pending_leg_tx FOREIGN KEY (tenant_id, transaction_id)
        REFERENCES transactions (tenant_id, transaction_id) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_pending_legs_lookup
    ON pending_legs (tenant_id, correlation_key, leg_type);

-- Backfill: every currently UNRESOLVED leg is pending.
INSERT INTO pending_legs (transaction_id, tenant_id, correlation_key, leg_type, amount, currency, event_timestamp, expires_at)
SELECT transaction_id, tenant_id, COALESCE(correlation_key, order_id), type, amount, currency, event_timestamp,
       COALESCE(expires_at, created_at + INTERVAL '5 minutes')
FROM transactions
WHERE status = 'UNRESOLVED'
ON CONFLICT (transaction_id) DO NOTHING;
