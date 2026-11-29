# ADR 0022: Pending leg state lives in Postgres (`pending_legs`), Redis is a cache

- **Status:** Accepted
- **Date:** 2026-11-30
- **Source:** task G1.3 (and G1.1 key, G3.1 alternative); open decision 7

## Context
In-flight (unmatched) legs were held in the Redis window buffer with a 35 s TTL. A TTL expiry, restart or flush lost them. Option (a) was a Postgres `pending_legs` table with `FOR UPDATE SKIP LOCKED`. Option (b) was a Kafka Streams windowed join (G3.1).

## Decision
Option (a). Table `pending_legs` (V14) holds one row per UNRESOLVED leg, written in the same DB transaction as the `transactions` row, and deleted when the leg is matched or failed. `MatchingEngineService` claims counterparts with `SELECT ... FOR UPDATE SKIP LOCKED` (`PendingLegRepository.lockCounterparts`) and removes them with a delete whose row count (0 or 1) is the claim. The Redis buffer (`WindowBufferService`) stays as a fast path: a cache hit still has to win the `pending_legs` delete, so a stale cache entry cannot cause a double match.

Lookups, cache keys and the Kafka record key all use the **correlation key** (G1.1): `tenantId:correlationKey`, where `correlationKey` is an optional field on `TransactionEvent` that defaults to `orderId`. All legs of one correlation key land on one partition, in order.

## Deviation from the task text
The task asked for `UNIQUE (tenant_id, correlation_key, leg_type)`. That allows only one pending leg per side per key, which makes partial payments and split captures (G1.6, ADR 0025) impossible. Uniqueness is per `transaction_id` (primary key, with a composite FK to `transactions`), and `(tenant_id, correlation_key, leg_type)` is a non-unique index. Duplicate delivery of one leg is still prevented (primary key and the inbox, ADR 0024).

## Consequences
- A Redis flush or restart loses nothing. Matching survives it.
- One extra indexed query per unmatched leg; acceptable at the target volume.
- The Kafka Streams variant (G3.1) remains a stretch alternative; trade-off recorded there.
- Not verified without Postgres: the SKIP LOCKED behaviour under real concurrency and the V14 migration (written, not executed in this environment).
