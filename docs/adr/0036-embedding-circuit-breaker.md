# 0036 Embedding circuit breaker and re-classification queue (G3.3)

Status: accepted

## Context
Every failure event needs an embedding. When Ollama (or OpenAI) is slow or down, each record blocked its listener
thread, then went through the blocking 3x1s error handler, then to the DLQ: a provider outage became lost diagnoses.

## Decision
`ResilientEmbedder` wraps `EmbeddingService.embed` with a time limiter (5s), a circuit breaker (50% failure rate,
5 calls minimum, 30s open) and a bulkhead (8 concurrent, no queueing), using Resilience4j core libraries (no Spring
starter, no annotations, explicit and unit-testable). Any failure becomes `EmbeddingUnavailableException`.

The consumer then saves a `NEEDS_REVIEW` suggestion (`reasoning` starts `reason=EMBEDDING_UNAVAILABLE`), writes a
row to `reclassification_queue` (V24, payload = the failure event JSON) and returns normally, so the offset commits.
`ReclassificationJob` (30s) skips while the circuit is open, otherwise re-runs classification; a normal result
replaces the suggestion (deterministic id) and deletes the queue row; after 10 attempts the row is `EXHAUSTED`.

## Consequences
- No new column on `resolution_suggestions`; the reason is carried in `reasoning` and in the queue row.
- Metrics: `reconguard.ai.embedding.circuit.state` (0/1/2), `reconguard.ai.embedding.unavailable.total`.
- Only embedding failures are parked; vector-search or DB errors still use the existing retry then DLQ path.
- The queue table has no RLS (the worker binds no tenant), like `resolution_suggestions`.
- Verified with unit tests (breaker opens, timeout, parking). Queue SQL (Postgres `ON CONFLICT`) is not run here.
