# ADR 0019: Tenant isolation strategy

- **Status:** Accepted
- **Date:** 2026-11-29
- **Source:** task F3; summarises ADR 0012, 0016

## Context
Isolation is needed at the edge, in messaging, in Redis and in Postgres.

## Decision
Shared infrastructure, logical isolation everywhere:
- Edge: the `X-Tenant-Id` header sets `TenantContext`; the HMAC secret is looked up per tenant (`reconguard.webhook.secrets.<tenant>`); a body `tenantId` that differs from the header is rejected (400).
- Kafka: shared topics, tenant in key and payload (ADR 0016).
- Redis: tenant is part of every key (`reconguard:cache:idempotency:{tenant}:{txId}`, `reconguard:window:buffer:{tenant}:{orderId}`).
- Postgres: `tenant_id` column on every tenant table, included in unique keys and the composite FK (ADR 0012).
- Management API: bearer JWT (D1).

## Consequences
- Leakage prevention is by code and tests, plus Postgres RLS on the engine-owned tables (ADR 0026, G1.7). RLS only binds non-superuser roles.
- Every new query, key or metric must carry the tenant; metrics use a `tenant` tag but never per-entity ids (ADR 0013).
