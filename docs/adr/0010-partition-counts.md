# ADR 0010: Topic partition counts

- **Status:** Accepted – implemented (A3.15, PC.4)
- **Date:** 2026-11-25, updated 2026-11-28
- **Source:** DISCREPANCY_REPORT §2; task 0F.20; PC.4

## Context

The guide sets 12 partitions for orders and payments, and 6 for failures. Originally topics were auto-created with the broker default of 1 partition. The engine then declared its topics with a single shared count (6), and ingestion declared nothing, so starting ingestion first could auto-create `reconguard.transactions.raw` with 1 partition and later growth would break key-to-partition ordering.

## Decision

- Raw transactions topic: **12** partitions (`reconguard.kafka.raw-partitions`). Failures topic: **6** (`failure-partitions`). Raw DLQ: **6** (`dlq-partitions`; the recoverer sends with partition -1, so it need not match the source).
- Partition key is `tenantId:orderId` (G1.1).
- Topics are declared by `NewTopic` beans in the engine; ingestion declares the raw topic too with the same name and count, so start order does not matter.
- Broker auto-create is disabled in `compose.yaml` (`KAFKA_AUTO_CREATE_TOPICS_ENABLE=false`), so a missing declaration fails loudly instead of silently creating a 1-partition topic.

## Consequences

- Raising a partition count later re-maps keys; do it only with the pipeline drained.
- Max consumer replicas (HPA, E4) must stay ≤ 12.
- Tests override counts to 3 via the same properties.
- **Keep `reconguard.kafka.raw-partitions` identical in ingestion and engine.** Both declare the raw topic; if the counts differ, whichever starts last grows the topic and consumers only see the new partitions after a metadata refresh. The e2e test hit exactly this (ingestion 12 vs engine 3) and lost events until aligned.
