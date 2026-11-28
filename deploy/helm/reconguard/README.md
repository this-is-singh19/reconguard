# ReconGuard Helm chart

Deploys ingestion, engine, ai-worker (Deployment/Service/ConfigMap each), engine HPA + PDB.
Infra (Postgres+pgvector, Redis, Kafka, Zipkin, Ollama) is external; set `endpoints.*`.

```
helm lint deploy/helm/reconguard
helm install rg deploy/helm/reconguard -n reconguard --create-namespace
```

## Secrets
Default: reference existing Secrets (`secrets.*.existingSecret`), none in values. Keys:
db -> `username`, `password`; webhook -> `default` (env `RECONGUARD_WEBHOOK_SECRETS_DEFAULT`, tenant `default`;
more tenants need extra secretKeyRef env entries); redis -> `password`.
`secrets.create=true` renders a dev-only Secret.

## Probes
All apps enable `management.endpoint.health.probes`: liveness `/actuator/health/liveness`,
readiness `/actuator/health/readiness`. Engine readiness includes db+redis; ai-worker includes db+aiWorker.

## Autoscaling
Engine HPA (min 2, max 20) on external metric `kafka_consumergroup_lag` (group
`reconguard-reconciliation-group`, topic `reconguard.transactions.raw`). Needs kafka-exporter and
prometheus-adapter (or KEDA) exposing it; the metric name must match the adapter rule name.
Raw topic has 12 partitions, so replicas above 12 idle until partitions are raised.

## Decision: namespaces
One namespace per release. Per-tenant namespaces are OUT OF SCOPE: tenancy is row-level in shared
Postgres/Kafka/Redis (ADR 0012, row-level multitenancy), so a namespace per tenant would isolate nothing
and multiply deployments. Revisit only if a tenant needs a dedicated cluster/DB (deploy another release then).
