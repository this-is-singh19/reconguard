-- G1.1 / G1.2: correlation key, gateway and per-leg expiry on transactions; per-gateway SLA profiles.
-- Lifecycle (G1.2): UNRESOLVED (the PENDING state) -> MATCHED | LATE_MATCHED | FAILED. EXPIRED is the transient
-- moment the sweeper sees expires_at < now; it is not stored. LATE_MATCHED = a FAILED leg closed by a late counterpart.
ALTER TABLE transactions
    ADD COLUMN IF NOT EXISTS correlation_key VARCHAR(128),
    ADD COLUMN IF NOT EXISTS gateway VARCHAR(64),
    ADD COLUMN IF NOT EXISTS expires_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS match_group_id UUID;

UPDATE transactions SET correlation_key = order_id WHERE correlation_key IS NULL;

CREATE INDEX IF NOT EXISTS idx_tx_tenant_corr_status
    ON transactions (tenant_id, correlation_key, status);

CREATE INDEX IF NOT EXISTS idx_tx_unresolved_expiry
    ON transactions (expires_at) WHERE status = 'UNRESOLVED';

-- How long a leg of this tenant/gateway may wait for its counterpart before it is failed.
-- No row for a gateway: the default reconguard.window.expiry applies.
CREATE TABLE IF NOT EXISTS gateway_profiles (
    tenant_id   VARCHAR(64) NOT NULL REFERENCES tenants(tenant_id),
    gateway     VARCHAR(64) NOT NULL,
    sla_seconds INTEGER     NOT NULL CHECK (sla_seconds > 0),
    created_at  TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (tenant_id, gateway)
);
