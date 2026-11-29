# ADR 0015: pgvector HNSW index instead of IVFFlat

- **Status:** Accepted
- **Date:** 2026-11-29
- **Source:** task F3; migrations V4, V7

## Context
`known_issues.embedding` and `reconciliation_failures.context_embedding` are `vector(768)`, searched by cosine distance (top-K). IVFFlat needs existing data to build good lists and periodic re-training (`lists`, `probes`). The known-issue set is small, grows by inserts, and is seeded after table creation.

## Decision
Use `USING hnsw (embedding vector_cosine_ops) WITH (m = 16, ef_construction = 64)` (V7). Tune recall at query time with `hnsw.ef_search` if needed.

## Consequences
- No training step; inserts keep the index valid; better recall/latency trade-off at this size.
- Higher build time and memory than IVFFlat; irrelevant for a small table, revisit above millions of rows.
- The operator class `vector_cosine_ops` must match the cosine operator used in `VectorSearchRepository`.
