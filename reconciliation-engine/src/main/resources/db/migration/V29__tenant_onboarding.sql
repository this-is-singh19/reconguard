-- G5.9: tenant onboarding. Only the SHA-256 of the generated webhook secret is kept here (the plaintext is returned once
-- by POST /api/v1/admin/tenants and must be provisioned into ingestion-service, see ADR 0044).
ALTER TABLE tenants ADD COLUMN IF NOT EXISTS webhook_secret_hash VARCHAR(64);
ALTER TABLE tenants ADD COLUMN IF NOT EXISTS onboarded_by VARCHAR(128);
