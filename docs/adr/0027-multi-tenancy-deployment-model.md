# ADR 0027: Multi-tenancy deployment model: shared worker pool by default

- **Status:** Accepted
- **Date:** 2026-11-30
- **Source:** task G1.8; builds on ADR 0012, 0016, 0019

## Context
The guide said "one namespace per tenant" and also "one HPA" and shared consumer groups. Those cannot all be true: a namespace per tenant means a deployment, HPA and consumer group per tenant, which contradicts shared topics.

## Decision
- **Default (all tenants):** one shared worker pool. One engine Deployment and one HPA per environment, one consumer group (`reconguard-reconciliation-group`) over the shared topics (ADR 0016), one Postgres with row isolation and RLS (ADR 0012, 0026). The Helm chart installs one release into one namespace.
- **Per-tenant quotas, not per-tenant pods.** Fairness comes from quotas. Today: the Redis sliding-window rate limiter on the management API, per tenant (`reconguard.ratelimit.*`). Not built yet: an ingestion-side per-tenant rate limit and a per-tenant consumer concurrency cap; until then one very noisy tenant shares partitions with the others (accepted risk, see ADR 0016).
- **Enterprise option (not built):** an isolated release (own namespace, own Kafka topic set, own database or schema) for a tenant whose contract requires it. It is another `helm install` of the same chart with different values, not a new code path.
- Per-tenant namespaces are not the default and are not created at onboarding.

## Consequences
- The autoscaling, partition and consumer-group numbers in the docs describe the shared pool only (max 12 replicas = raw partitions, ADR 0010).
- Tenant onboarding stays a row insert (G5.9), with no Kubernetes or Kafka change.
- Open follow-ups: ingestion quota, per-tenant consumer cap, the enterprise values file.
