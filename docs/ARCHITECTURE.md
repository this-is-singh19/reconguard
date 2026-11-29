# ReconGuard Architecture: Decisions and Status

This page replaces the guide values that disagree with the code. Each row links to an ADR in `docs/adr/`. Status is what the code does **today**. "Planned" means the decision is adopted but not implemented yet (task ID given).

Root `architecture` and `reconguard_architecture.pdf` carry the original guide values and are marked as superseded by this page (PC.10); this page wins on any conflict.

## Stack

| Item | Decision | Status | ADR |
|---|---|---|---|
| Spring Boot | 3.5.13 | In code | [0001](adr/0001-spring-boot-3.5.md) |
| AI library | Spring AI 1.1.8 (Ollama starter), not LangChain4j | In code | [0002](adr/0002-spring-ai-over-langchain4j.md) |
| Java | 21 toolchain | In code | – |

## Data model

| Item | Decision | Status | ADR |
|---|---|---|---|
| Ids | `VARCHAR(64)` natural keys (`reconciliation_failures.id` is UUID) | In code | [0003](adr/0003-varchar-natural-ids.md) |
| `known_issues` columns | `issue_id, pattern_name, category, description, recommended_action, embedding` | In code | [0004](adr/0004-known-issues-column-names.md) |
| `known_issues` tenant / threshold columns | `tenant_id` (NULL = global), `confidence_threshold` (optional per-issue override of the 0.75 cutoff) | In code (V18, G1.9) | [0004](adr/0004-known-issues-column-names.md) |
| `resolution_suggestions` link | `transaction_id` + composite FK to `transactions` | In code. Link to failure id planned (A2.8) | – |

## AI classification

| Item | Decision | Status | ADR |
|---|---|---|---|
| Thresholds | ≥0.90 `AUTO_RESOLVED`, ≥0.75 `AUTO_CLASSIFIED`, else `NEEDS_REVIEW` | In code | [0005](adr/0005-single-ai-threshold-set.md) |
| 0.85 threshold | Dropped | Removed from guide | [0005](adr/0005-single-ai-threshold-set.md) |

## Matching

| Item | Decision | Status | ADR |
|---|---|---|---|
| Amount tolerance | ±0.02 (`reconguard.matching.max-amount-difference`) | In code. ±0.01 dropped | [0006](adr/0006-matching-tolerances.md) |
| Timestamp tolerance | ±120 s (`reconguard.matching.max-time-window`) | In code | [0006](adr/0006-matching-tolerances.md) |
| Per-tenant tolerances | – | Planned (G2.3) | [0006](adr/0006-matching-tolerances.md) |

## Ingestion

| Item | Decision | Status | ADR |
|---|---|---|---|
| Signature header | `X-Webhook-Signature: sha256=<hmac>` | Planned (G5.1). Code reads `X-Signature`, bare hex | [0007](adr/0007-webhook-signature-header.md) |
| `messageId` / `correlationKey` on canonical event | Unique per delivery / partition+match key (defaults to `orderId`) | In code (G1.4, G1.1) | [0008](adr/0008-message-id.md), [0024](adr/0024-db-authoritative-idempotency.md) |
| Producer idempotence | `acks=all` + `enable.idempotence=true` | In code in ingestion (A4.8) and engine (PC.10) | [0009](adr/0009-producer-idempotence.md) |

## Kafka topics

| Item | Decision | Status | ADR |
|---|---|---|---|
| Raw transactions topic | Partition key `tenantId:correlationKey` (correlationKey defaults to `orderId`) | In code (G1.1) | [0022](adr/0022-pending-state-in-postgres.md) |
| Topic topology | Shared topics (raw, failures, one DLQ each), no per-tenant topics; tenant in key, payload and `X-Tenant-Id` header | In code (G1.5) | [0016](adr/0016-single-shared-topic.md) |
| Headers | `X-Tenant-Id`, `X-Correlation-Id`, `traceparent` pass-through | In code (PC.8) | – |
| Partition counts | 12 raw, 6 failures, 6 DLQs; broker auto-create off | In code (PC.4). Ingestion and engine must use the same raw count | [0010](adr/0010-partition-counts.md) |
| Metric naming | `reconguard.*` prefix, `tenant` tag, `application` common tag, no per-entity id tags | Implemented (PC.6) | [0013](adr/0013-metric-naming.md) |

## Window lifecycle

| Item | Decision | Status |
|---|---|---|
| Redis buffer TTL | `reconguard.window.buffer-ttl` (35 s) | In code (PC.3) |
| UNRESOLVED expiry | `reconguard.window.expiry` (5 m), then FAILED + failure event | In code (PC.3) |
| Sweeper interval | `reconguard.sweeper.interval-ms` (60 s); rows locked `SKIP LOCKED`, events only for rows moved to FAILED | In code (PC.1) |
| Tenant rows | Created on first event by the engine (`TenantProvisioner`) | In code (PC.2); onboarding API planned (G5.9) |

## Open items

- Delivery semantics: at-least-once delivery with idempotent processing (inbox table), never "exactly-once" (ADR 0024).
- Pending-leg state: Postgres `pending_legs` is the source of truth, Redis is a cache (ADR 0022). Lifecycle and per-gateway SLA: ADR 0023. Match cardinality: ADR 0025.
- Tenant isolation: repository filter plus Postgres RLS (ADR 0026); deployment model (ADR 0027).
- Autoscaling: KEDA Kafka scaler (or prometheus-adapter on `kafka_consumergroup_lag`), max replicas at most 12 = raw partitions (ADR 0010).
- Management API, RBAC, rate limiting: D, E phases.
