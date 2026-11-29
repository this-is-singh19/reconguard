# ADR 0016: Shared topics, not per-tenant topics

- **Status:** Accepted
- **Date:** 2026-11-29
- **Source:** task F3, G1.5; complements ADR 0010, 0012

## Context
The original guide proposed `{tenantId}` topics and a per-tenant DLQ. Topic count would grow with tenants, each needing partitions, ACLs and subscriptions (pattern subscriptions are fragile).

## Decision
One topic per event kind: `reconguard.transactions.raw`, `reconguard.transactions.failures`, and a single DLQ `reconguard.transactions.raw.DLQ`. Tenant travels in the payload and the `X-Tenant-Id` header; the record key includes tenant and order (see `docs/ARCHITECTURE.md`), so one order's legs stay on one partition, in order. Partition counts: ADR 0010.

## Topology (G1.5)
- Three shared topic names per environment (raw, failures, and a DLQ for each of them). The sizes follow ADR 0010: raw 12, failures 6, DLQs 6. At 1,000 tenants this stays at 4 topics (about 30 partitions), not tens of thousands.
- Max consumer replicas (HPA/KEDA) are capped at the raw partition count: `autoscaling.maxReplicas: 12` in the Helm chart.
- Optional dedicated topics for an enterprise tier are not built. If a contract needs them, add a second topic set with its own consumer group and route by tenant at ingestion; the engine code already reads topic names from `reconguard.topics.*`.

## Consequences
- Onboarding a tenant needs no broker change.
- Noisy tenants share partitions; mitigated by key spread and later per-tenant rate limiting (D/E phases).
- Per-tenant retention or physical isolation is not possible; revisit only if a contract demands it (see ADR 0012).
