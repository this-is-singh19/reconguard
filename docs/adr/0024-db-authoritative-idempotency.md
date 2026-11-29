# ADR 0024: Database-authoritative idempotency, at-least-once delivery

- **Status:** Accepted
- **Date:** 2026-11-30
- **Source:** task G1.4; supersedes the consequence note in ADR 0011 and implements ADR 0008

## Context
Duplicate detection relied on Redis SETNX (ingestion and engine). Redis can be flushed or lose a key, so it cannot be the authority. The canonical event had no `messageId`.

## Decision
- Delivery is **at-least-once**; effects are made **idempotent**. The docs no longer claim exactly-once.
- `TransactionEvent` gets two optional fields: `messageId` and `correlationKey` (older JSON without them still deserializes; both default sensibly).
- Ingestion stamps `messageId = <X-Idempotency-Key>:<transactionId>`. Scoping by transaction id means a client key reused after the 24 h Redis TTL for a different transaction is never mistaken for a duplicate.
- Table `inbox_messages (tenant_id, message_id) PRIMARY KEY` (V15). `MatchingEngineService.reconcile` checks it first and inserts the row in the same DB transaction as the leg, so "seen" and "effect persisted" commit or roll back together. Events without a `messageId` use `transactionId`.
- A redelivered leg that is already in a terminal state (`MATCHED`, `LATE_MATCHED`, `FAILED`) is dropped even with a new message id, so a replay can never reset it to `UNRESOLVED`.
- Redis SETNX (`IdempotencyGuard`) stays as the cheap first filter; when the claim exists but no row does, the consumer reprocesses (existing A3.2 behaviour).

## Consequences
- `inbox_messages` grows without bound; a retention job (delete rows older than the Kafka retention) is a follow-up.
- Wire format change: new optional fields on the Kafka JSON; consumers on old code ignore them only if they tolerate unknown properties (the engine and ingestion share the record, so deploy them together).
