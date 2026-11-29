# 0040 Rules-first classification chain (G4.1)

Status: accepted

## Context
Every failure went through embedding + vector search, even when a deterministic fact (duplicate, a fractional JPY
amount, a missing leg on a SEPA gateway) already explains it. That costs an embedding call, depends on the embedding
provider being up, and is harder to explain.

## Decision
- Chain: (1) `RuleBasedClassifier` -> (2) hybrid vector search -> (3) optional LLM explanation (not built, G4.8).
- Rules implemented: `DUPLICATE`, `ZERO_DECIMAL_MISMATCH`, `REFUND_BEFORE_SETTLEMENT`, `FX_DRIFT`, `SETTLEMENT_LAG`
  (async gateways from `reconguard.ai.rules.async-gateways`, default sepa/ach/bank_transfer/wire/sofort).
  A rule hit skips the embedding entirely and writes an `AUTO_CLASSIFIED` suggestion with a fixed 0.95 score.
  Rules never produce `AUTO_RESOLVED`; auto-apply stays behind G4.4.
- Hybrid search: `known_issues.gateway` / `error_code` (nullable pins, migration V25). The SQL excludes issues pinned
  to another gateway or error code before cosine ranking.
- `resolution_suggestions.classifier` = `RULE | VECTOR | LLM`; counter `reconguard.ai.classifier.total{classifier}`.

## Consequences
- The failure event carries no amount delta, counterpart leg or payment method, so rules key on `failureReason`,
  `errorCode`, currency, amount scale, gateway. An "amount delta within FX band" rule needs the event enriched (a
  contract change under ADR 0038) and is not built. The amount-band SQL filter is likewise not built.
- A rule-classified failure has no `context_embedding`, so G4.6 clustering will not see it (acceptable: it is explained).
- Rule text matching is a heuristic and can misfire on free text; the `classifier` column lets G4.7 measure that.
- Vector SQL (hybrid filter) is only exercised against real Postgres; not run here (no Docker).
