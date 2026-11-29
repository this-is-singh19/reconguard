# 0039 Back-pressure and per-tenant fairness (G3.6)

Status: accepted

## Context
Topics are shared across tenants (ADR 0016) and the worker pool is shared (ADR 0027). A burst from one tenant fills
partitions and, with a single listener thread, delays everyone behind it.

## Decision
- The raw listener now runs `reconguard.kafka.consumer-concurrency` (default 4) threads per container.
- `TenantConcurrencyLimiter` caps records of one tenant processed at the same time
  (`reconguard.fairness.max-inflight-per-tenant`, default 2, optional per-tenant `tenant-overrides`). A record that
  cannot get a slot within `acquire-timeout` (2s) throws `TenantThrottledException`; the retry topics from ADR 0035
  delay it without blocking the partition, so other tenants' records keep flowing. With default numbers one tenant
  can occupy at most half of the threads.
- Metrics: `reconguard.recon.tenant.inflight` (gauge, tag `tenant`) and `reconguard.recon.tenant.throttled`.

## Why not Kafka client quotas
Broker quotas are keyed by client id or authenticated user. Our producers and consumers are shared across tenants,
so a quota cannot isolate one tenant. A per-tenant quota would have to sit at the ingestion edge (not built; see
G1.8 follow-up).

## Consequences
- Sustained throttling of one tenant eventually exhausts its retries and lands those records on the DLQ, where the
  admin API (ADR 0037) can re-drive them. This is deliberate: it surfaces the overload instead of hiding it.
- The cap is per instance, not cluster-wide.
- Unit-tested (cap, isolation between tenants, release, override). Not load-tested.
