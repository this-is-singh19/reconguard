# ADR 0017: Direct Kafka publish now, transactional outbox deferred

- **Status:** Superseded by ADR 0028 (transactional outbox, G2.1) for engine failure events; ingestion still publishes directly
- **Date:** 2026-11-29
- **Source:** task F3

## Context
Two publishers exist. Ingestion publishes a webhook event and waits for the broker ack before answering 202; it has no DB write, so no dual-write. The engine writes UNRESOLVED/FAILED rows to Postgres and publishes a failure event, so DB and Kafka can diverge on a crash between the two.

## Decision
Publish directly with idempotent producers (`acks=all`, `enable.idempotence=true`, ADR 0009). At-least-once is made safe by consumer idempotency (`IdempotencyGuard`, `transactions` unique key) and by the sweeper emitting events only for rows it moved to FAILED. A transactional outbox in the engine (G2.1) is deferred.

## Consequences
- Worst case on a crash: a FAILED row without an event (no AI suggestion) or a duplicate event (the worker must tolerate it).
- Revisit when failure events must never be lost; the outbox table would be added by a Flyway migration in the engine.
