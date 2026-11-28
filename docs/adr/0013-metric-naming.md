# ADR 0013: Metric naming and tag convention

Status: Accepted (PC.6)

## Decision
- Every custom meter starts with `reconguard.` (Micrometer dotted form; Prometheus renders `reconguard_..._total`, `_seconds_bucket`).
- Shape: `reconguard.<area>.<thing>[.<unit/qualifier>]`, areas: `ingest`, `recon`, `ai`.
- Tenant tag name is `tenant` (not `tenant_id`). Dashboards and alerts group by `tenant`.
- Every app sets common tag `application` (`management.metrics.tags.application=${spring.application.name}`) in all three apps.
- Cardinality rule: tags must be bounded. Never tag with `transactionId`, `orderId`, `issueId`, `messageId` or other per-entity ids. Allowed: `tenant` (only while the tenant count stays below ~100; above that drop it or aggregate), `status`/`outcome`/`result`, `category`, `currency`, `model`.

## Renames
| Old | New |
|---|---|
| `recon.matching.outcomes` | `reconguard.recon.matching.outcomes` |
| `recon.match.latency` | `reconguard.recon.match.latency` |
| `recon.ai.classification_rate` | `reconguard.ai.classification.rate` |

## New (PC.7, `ReconMetrics` + ingestion)
`reconguard.ingest.idempotency.duplicates`, `reconguard.recon.idempotency.duplicates`, `reconguard.recon.dlq.persisted`, `reconguard.recon.sweeper.outcomes`, `reconguard.recon.sweeper.duration`, `reconguard.recon.failures.published`, `reconguard.recon.window.buffer.lookups`, `reconguard.recon.leg.age.at.match`.

## Consequences
Old names disappear from Prometheus; any external query must be updated. The AI Grafana dashboard now groups by `tenant`.
