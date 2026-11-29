# 0037 Dead-letter admin API (G3.4)

Status: accepted

## Decision
`dead_letter_events` (A3.3) gains `payload`, `message_key`, `stack_summary`, `status` (DEAD, REDRIVEN, DISCARDED),
`resolved_at`, `resolved_by` (migration V24). `DeadLetterConsumer` stores the event JSON and the first 8 stack lines.
`/api/v1/admin/dead-letters` lists, inspects, re-drives and discards, always filtered by the JWT tenant (a foreign
id is a 404). Reads need RECON_VIEWER or RECON_ADMIN, writes RECON_ADMIN.

Re-drive publishes the stored event to the raw topic with message id `dlq:<id>`. The inbox (G1.4) would drop the
original message id as a duplicate if the failed attempt had been recorded, so a fresh id is required; the leg-level
idempotency (DB row per transaction id) still prevents a double effect. A row can be re-driven or discarded once.
Rows with no payload (poison bytes that failed deserialisation) can only be discarded.

Metric `reconguard.recon.dlq.depth` counts DEAD rows (all tenants, refreshed every 15s, no tenant tag to bound
cardinality). Alert `DlqDepthHigh` fires at more than 10 for 5 minutes.

## Not done
No CLI (the API and the runbook cover the use case). No bulk re-drive. The payload column holds business data, so the
erasure endpoint (ADR 0033) does not yet clear it; follow-up.
