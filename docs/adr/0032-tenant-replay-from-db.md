# ADR 0032: Tenant replay by re-publishing from the database

- **Status:** Accepted
- **Date:** 2026-11-30
- **Source:** task G2.5

## Context
After a config fix or an outage, failed legs had no way back into matching, and a Kafka offset reset replays every tenant of the consumer group and only what the topic still retains.

## Decision
`POST /api/v1/admin/replays` (RECON_ADMIN, tenant from the JWT) re-publishes the tenant's stored legs for an event-time range from Postgres to the raw topic (`ReplayService`). FAILED legs are reopened first (UNRESOLVED, new SLA window, pending row restored, failure row and AI suggestion closed). Message ids are `replay:<replayId>:<transactionId>`. Safety comes from existing mechanisms: the G1.4 inbox drops repeated message ids and the engine never resets a terminal leg, so repeating a replay or including MATCHED legs is a no-op. The offset-reset procedure stays documented in the runbook for events that never reached the database.

## Consequences
- Limited to 5000 legs per call (synchronous publish); larger backfills are done in slices.
- A reopened leg that never matches fails again and, via the sweeper, re-emits a failure event through the outbox; its resolved failure row is reopened, not duplicated.
- Offset reset is per consumer group, so it cannot target one tenant.
