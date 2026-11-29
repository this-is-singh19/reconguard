# ADR 0028: Transactional outbox with a polling relay

- **Status:** Accepted
- **Date:** 2026-11-30
- **Source:** task G2.1 (supersedes the "after-commit publish" of A3.7)

## Context
The sweeper marked legs FAILED and published the failure event in a transaction `afterCommit` hook. A crash or broker outage between commit and send lost the event: the leg was FAILED but the AI worker never saw it.

## Decision
`outbox_events` (V19) is written in the same DB transaction as the state change (`OutboxService.enqueueFailure`). `OutboxRelay` (`@Scheduled`, default 1 s) locks a batch with `FOR UPDATE SKIP LOCKED`, sends each row to Kafka, waits for the ack and sets `published_at`. The first failed send stops the batch (key order preserved), increments `attempts` and records `last_error`. Published rows are purged after `reconguard.outbox.retention` (default 7 days). The table is under row-level security like the other tenant tables; the relay runs in system scope.

A polling relay was chosen over Debezium's outbox router: no extra infrastructure (Kafka Connect), fine for the current volume. Debezium can read the same table later without a schema change.

## Consequences
- Delivery is at-least-once: a crash between broker ack and commit re-sends the row. The AI worker already upserts suggestions per transaction (idempotent).
- Latency of a failure event is the poll interval plus commit time.
- `FailurePublisher.publishFailure` (direct send) remains for tooling and tests; production failure emission goes through the outbox.
- Verified with mocks only; the SKIP LOCKED path needs Postgres and was not run here.
