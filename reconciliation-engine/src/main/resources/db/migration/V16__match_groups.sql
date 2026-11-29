-- G1.6: 1:N / N:1 matching. A group hangs off an anchor leg (the larger leg, or the payment for settlement/fee/
-- reversal legs). Attached legs reduce residual_amount; the group closes when |residual| <= tolerance.
CREATE TABLE IF NOT EXISTS match_groups (
    group_id              UUID           PRIMARY KEY,
    tenant_id             VARCHAR(64)    NOT NULL REFERENCES tenants(tenant_id),
    correlation_key       VARCHAR(128)   NOT NULL,
    anchor_transaction_id VARCHAR(64)    NOT NULL,
    currency              VARCHAR(3)     NOT NULL,
    anchor_amount         NUMERIC(18, 4) NOT NULL,
    attached_amount       NUMERIC(18, 4) NOT NULL DEFAULT 0,
    residual_amount       NUMERIC(18, 4) NOT NULL,
    status                VARCHAR(16)    NOT NULL DEFAULT 'OPEN',
    created_at            TIMESTAMPTZ    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at            TIMESTAMPTZ,
    CONSTRAINT uq_match_group_anchor UNIQUE (tenant_id, anchor_transaction_id)
);

CREATE INDEX IF NOT EXISTS idx_match_groups_corr ON match_groups (tenant_id, correlation_key);
