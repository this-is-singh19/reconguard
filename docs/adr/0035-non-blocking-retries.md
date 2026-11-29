# 0035 Non-blocking retries with retry topics (G3.2)

Status: accepted

## Context
`DefaultErrorHandler` with exponential back-off sleeps on the listener thread, so one failing record halts its
partition for 1s + 2s + 4s. Under a dependency outage this stalls every tenant on that partition.

## Decision
`TransactionConsumer` is annotated `@RetryableTopic`: 4 attempts, delays 1s, 4s, 16s on topics
`<raw>-retry-1000`, `<raw>-retry-4000`, `<raw>-retry-16000`, then the existing shared DLQ `<raw>.DLQ` (ADR 0016
stays: single DLQ topic, read by `DeadLetterConsumer`). `IllegalArgumentException` and `NullPointerException` skip
retries. Retry topics keep the source partition, so `reconguard.kafka.dlq-partitions` now defaults to 12 (= raw) to
let the shared DLQ accept any source partition (ADR 0010 amended). `DeadLetterConsumer` strips the `-retry-N` suffix
when persisting `original_topic`. The `DefaultErrorHandler` on the factory now only serves the DLQ listener.

## Consequences
- Partitions keep flowing during retries. Ordering within a key is not guaranteed across a retry (the leg is
  re-delivered later); matching is order-independent by design (ADR 0013), so this is acceptable.
- Retry delay is approximate (the container pauses the retry partition until the due time).
- Verified with an embedded-broker test (4 deliveries then DLT). The Testcontainers IT
  `EngineRuntimeIntegrationTest.dbFailureEndsInRetryThenDlq` should still hold (4 saves) but was not run (no Docker).
- The AI worker's failure consumer keeps its blocking 3x1s handler; G3.3 removes the main reason it blocks.
