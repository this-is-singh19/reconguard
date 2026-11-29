-- G2.3: per-tenant matching rules as JSON, parsed into TenantConfig. '{}' = every global default applies.
-- Keys: amountTolerance, matchTimeWindowSeconds, gatewaySlaSeconds {gateway: seconds}, autoResolveEnabled, enabledGateways [..]
ALTER TABLE tenants ADD COLUMN IF NOT EXISTS config JSONB NOT NULL DEFAULT '{}'::jsonb;
