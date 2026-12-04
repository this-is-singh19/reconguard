-- G4.5: anomaly guard. Records suspicious traffic patterns (volume spike, mismatch-rate spike, burst, near-duplicate payments).
CREATE TABLE IF NOT EXISTS anomalies (
    id          BIGSERIAL PRIMARY KEY,
    tenant_id   VARCHAR(64)  NOT NULL,
    kind        VARCHAR(32)  NOT NULL,
    severity    VARCHAR(16)  NOT NULL,
    score       DOUBLE PRECISION,
    details     TEXT,
    detected_at TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_anomalies_tenant_time ON anomalies (tenant_id, detected_at DESC);
CREATE INDEX IF NOT EXISTS idx_anomalies_kind ON anomalies (tenant_id, kind, detected_at DESC);
