# ADR 0033: Data lifecycle: partitioning, retention and erasure

- **Status:** Accepted (partial: `transactions` is not partitioned)
- **Date:** 2026-11-30
- **Source:** task G2.6

## Context
Tables only grew. There was no retention, no archive and no way to honour an erasure request.

## Decision
**Partitioning.** `reconciliation_failures` is range-partitioned monthly by `created_at` (V23; partitions are created by `ensure_monthly_partitions`, run at startup and daily by `PartitionMaintenanceJob`, three months ahead, plus a DEFAULT partition as a safety net). Partitioning forces the key into every unique index, so the primary key becomes `(id, created_at)`, the "one failure per transaction" rule moves from the DB to the sweeper's existence check, and `resolution_suggestions.failure_id` loses its (ON DELETE SET NULL) foreign key.
`transactions` is **not** partitioned. Its primary key `transaction_id` is a global invariant (a transaction id owned by another tenant is rejected, A3.12) and `pending_legs` and `resolution_suggestions` cascade-delete from `transactions(tenant_id, transaction_id)`. Partitioning needs a composite key, which breaks both. It stays a documented option; at the current design, volume is handled by retention (below) and the `(tenant_id, correlation_key, status)` indexes.

**Retention and archival.** `RetentionService` (off by default, `reconguard.retention.*`): finished legs (MATCHED, LATE_MATCHED, RESOLVED, FAILED) older than `transactions-days` (365) are copied as JSON into `archived_records` (leg, AI suggestions, failure rows, match groups) and deleted, batch by batch in system scope; `archive-enabled=false` deletes without copying. `inbox_messages` are deleted after `inbox-days` (30; must exceed topic retention and replay windows). Outbox rows are purged by the relay (ADR 0028).

**Erasure.** `POST /api/v1/admin/erasure` (RECON_ADMIN) with a `subjectReference` (order id or correlation key) pseudonymises the identifier fields across transactions, pending legs, match groups and failures with one random token that is stored nowhere, clears `raw_payload_context`, the failure embedding and the AI suggestion text, and deletes archived copies and published outbox rows for the subject. Amounts, currencies, timestamps and transaction ids are kept: they are accounting records with a legal retention duty and identify no one without the cleared fields. `erasure_log` records tenant, row count and time, never the subject.

## Consequences
- Kafka messages inside topic retention and Redis keys (35 s to 24 h) still hold the reference; they expire on their own. Set topic retention to what the privacy policy promises.
- Migrations V22 and V23 use Postgres-only features (JSONB, `regclass`, partitions, pgvector index on a partitioned table). They are now exercised on real Postgres (pgvector/pg16) by `DataLifecyclePostgresIT` (full Flyway chain, partition maintenance idempotency, retention archive-then-delete, erasure). Still verify on a copy of production data before release; V23 copies the table, so allow time proportional to its size.
- `transactions` partitioning is a deliberate non-goal for now (see Decision); revisit with a composite-key redesign if volume demands it.
- Retention deletes cascade to `pending_legs` and `resolution_suggestions` through the existing foreign keys; UNRESOLVED legs are never selected.
