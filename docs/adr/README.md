# Architecture Decision Records

Format: Status / Context / Decision / Consequences. Status values:

- **Accepted** – decision matches the code today.
- **Accepted – implementation planned** – decision adopted; code does not do it yet (task ID in brackets).

| # | Title | Status |
|---|---|---|
| 0001 | Spring Boot 3.5.13 line | Accepted |
| 0002 | Spring AI 1.1.8 instead of LangChain4j | Accepted |
| 0003 | VARCHAR(64) natural ids | Accepted |
| 0004 | `known_issues` column names | Accepted (threshold and tenant columns added, G1.9) |
| 0005 | Single 0.90 / 0.75 AI threshold set (0.85 dropped) | Accepted |
| 0006 | Matching tolerances: amount 0.02, time 120 s | Accepted (per-tenant planned, G2.3) |
| 0007 | Webhook signature header `X-Webhook-Signature: sha256=` | Accepted – implementation planned (G5.1) |
| 0008 | `messageId` on the canonical event | Accepted – implementation planned (G1.4) |
| 0009 | Producer `enable.idempotence=true` | Accepted – implementation planned (A4.8) |
| 0010 | Topic partition counts | Accepted – implemented (A3.15) |
- [0011](0011-ingestion-dedup.md) Ingestion dedup on idempotency key only
- [0014](0014-virtual-threads-blocking-mvc.md) Virtual threads with blocking MVC
- [0015](0015-hnsw-over-ivfflat.md) HNSW over IVFFlat
- [0016](0016-single-shared-topic.md) Shared topics, not per-tenant
- [0017](0017-direct-publish-over-outbox.md) Direct publish now, outbox deferred (G2.1)
- [0018](0018-embedding-dimension-768.md) Embedding dimension 768
- [0019](0019-tenant-isolation-strategy.md) Tenant isolation strategy
- [0020](0020-fx-out-of-scope.md) FX out of scope (A3.13)
- [0021](0021-orders-arrive-via-webhook.md) Orders via webhook, no CDC (A4.9)
- [0022](0022-pending-state-in-postgres.md) Pending leg state in Postgres, correlation key (G1.1, G1.3)
- [0023](0023-lifecycle-and-gateway-sla.md) Leg lifecycle and per-gateway SLA (G1.2)
- [0024](0024-db-authoritative-idempotency.md) DB-authoritative idempotency, at-least-once (G1.4)
- [0025](0025-match-cardinality-and-groups.md) Match cardinality and match groups (G1.6)
- [0026](0026-rls-tenant-isolation.md) Tenant isolation: repository filter plus Postgres RLS (G1.7)
- [0027](0027-multi-tenancy-deployment-model.md) Shared worker pool by default (G1.8)
- [0028](0028-transactional-outbox.md) Transactional outbox, polling relay (G2.1)
- [0029](0029-money-type-and-fx-as-of-event-time.md) Money type, FX as of event time (G2.2)
- [0030](0030-per-tenant-config.md) Per-tenant rules in tenants.config (G2.3)
- [0031](0031-three-way-match-settlement-import.md) Three-way match, settlement file import (G2.4)
- [0032](0032-tenant-replay-from-db.md) Tenant replay from the database (G2.5)
- [0033](0033-data-lifecycle.md) Data lifecycle: partitioning, retention, erasure (G2.6)
- [0034](0034-kafka-streams-windowed-join.md) Kafka Streams windowed join, optional (G3.1)
- [0035](0035-non-blocking-retries.md) Non-blocking retries via retry topics (G3.2)
- [0036](0036-embedding-circuit-breaker.md) Embedding circuit breaker and re-classification queue (G3.3)
- [0037](0037-dlq-admin-api.md) Dead-letter admin API (G3.4)
- [0038](0038-schema-registry-avro-contracts.md) Avro contracts and Schema Registry, partial (G3.5)
- [0039](0039-per-tenant-fairness.md) Per-tenant fairness and back-pressure (G3.6)
- [0040](0040-rules-first-classification.md) Rules-first classification chain (G4.1)
- [0041](0041-embedding-context-template-versioning.md) Embedding context template versioning (G4.2)
- [0042](0042-suggestion-feedback-loop.md) Suggestion feedback loop and threshold calibration (G4.3)
- [0045](0045-keycloak-identity-provider.md) Keycloak identity provider (G5.4)
