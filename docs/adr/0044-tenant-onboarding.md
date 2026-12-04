# 0044 Tenant onboarding (G5.9)

`POST /api/v1/admin/tenants` (RECON_ADMIN) body `{tenantId, name, config?}`. Creates the `tenants` row (default or supplied
config), generates a 256-bit webhook secret, stores only its SHA-256 (V29), audits `TENANT_ONBOARDED` via AuditService.
201 returns the secret once; repeating the call returns 200 `created=false` with no secret and changes nothing.

Manual / optional steps (not automated):
- Provision the secret into ingestion-service: `POST /api/v1/admin/webhook-secrets/{tenantId}/rotate` with body `{"secret":"..."}`.
- No per-tenant DB partition exists (A1.8 partitions by time), so none is created.
- Kafka: topics are shared and keyed by order id; per-tenant ACLs/quotas, if wanted, are set with `kafka-configs.sh`
  (`--alter --add-config 'producer_byte_rate=...' --entity-type clients --entity-name <tenant-client>`).
