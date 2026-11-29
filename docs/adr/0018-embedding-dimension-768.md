# ADR 0018: Embedding dimension 768 (nomic-embed-text)

- **Status:** Accepted
- **Date:** 2026-11-29
- **Source:** task F3; V4, `EmbeddingDimensionCheck`

## Context
The AI worker embeds failure context locally through Ollama `nomic-embed-text` (768 dims, no API cost, data stays on the host). OpenAI `text-embedding-3-small` would be 1536 dims. Vector columns have a fixed dimension.

## Decision
Columns are `vector(768)`; `reconguard.ai.embedding.dimension=768`. `EmbeddingDimensionCheck` fails startup when the configured value differs from the column, and `KnownIssueEmbeddingBootstrap` embeds `known_issues` rows whose embedding is NULL. `OllamaEmbeddingService` is the only implementation (`reconguard.ai.provider=ollama`).

## Consequences
- Switching to a model with another dimension needs a migration, re-embedding every row and rebuilding the HNSW index (ADR 0015). Mixing models in one column is invalid because the vector spaces differ.
- Thresholds (ADR 0005) are calibrated for this model; re-tune after any model change.
