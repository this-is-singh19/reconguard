-- G1.9: known_issues can be tenant-specific (tenant_id NULL = global, visible to everyone) and can override the
-- AUTO_CLASSIFIED cutoff for that one issue. The global thresholds stay 0.90 / 0.75 (ADR 0005).
ALTER TABLE known_issues
    ADD COLUMN IF NOT EXISTS tenant_id VARCHAR(64) REFERENCES tenants(tenant_id),
    ADD COLUMN IF NOT EXISTS confidence_threshold NUMERIC(5, 4)
        CHECK (confidence_threshold IS NULL OR (confidence_threshold > 0 AND confidence_threshold <= 1));

CREATE INDEX IF NOT EXISTS idx_known_issues_tenant ON known_issues (tenant_id);
