# ADR 0030: Per-tenant rules in tenants.config

- **Status:** Accepted
- **Date:** 2026-11-30
- **Source:** task G2.3

## Context
Tolerance, match window, gateway SLAs and AI auto-resolution were global properties. Tenants differ (a SEPA tenant needs a 48 h SLA, a high-value tenant a zero tolerance).

## Decision
`tenants.config` JSONB (V21, default `{}`), parsed into the typed record `TenantConfig`: `amountTolerance`, `matchTimeWindowSeconds`, `gatewaySlaSeconds`, `autoResolveEnabled`, `enabledGateways`. An unset field means the global default (`reconguard.matching.*`, `reconguard.window.expiry`).
- `TenantConfigService` caches per tenant for 30 s. A save through `PUT /api/v1/tenant-config` (RECON_ADMIN, tenant from the JWT) evicts the local cache and publishes a Spring `TenantConfigChangedEvent`. Other engine instances see the change after at most one TTL; no cross-instance push (Redis pub/sub) for now. A stored value that does not parse is logged and ignored (defaults), so a bad edit cannot stop matching.
- Matching reads the rules per event. SLA precedence: tenant config per-gateway SLA, then `gateway_profiles` (G1.2), then the default window. A leg whose gateway is not in a non-empty `enabledGateways` is dropped with a warning and the `skipped_gateway` outcome counter; it is not persisted, so enabling the gateway later does not recover it (replay via G2.5 does).
- `autoResolveEnabled` is read by the AI worker (`TenantAutoResolvePolicy`, direct read of `tenants.config`, cached 30 s). Without the key, `reconguard.ai.auto-resolve-default` applies (default true, which keeps the pre-G2.3 behaviour). When not allowed, a score at or above 0.90 yields AUTO_CLASSIFIED instead of AUTO_RESOLVED. Set the default to false to make auto-resolution strictly opt-in.

## Consequences
- `TenantConfigRepository` and the worker policy use Postgres JSONB casts; verified with mocks only.
- The failure event contract is unchanged.
