# ReconGuard Runbook

Commands run from the repo root. Windows PowerShell: use `.\gradlew.bat` and `$env:NAME="value"`.

## 1. Start infrastructure

```bash
docker compose up -d
docker exec -it reconguard-ollama ollama pull nomic-embed-text
docker compose ps        # postgres/redis healthy
```

Ports: Postgres 5432, Redis 6379, Kafka 9092, Ollama 11434, Zipkin 9411, Prometheus 9090, Grafana 3000. Broker auto-create is off; the apps declare topics at startup (ADR 0010), so start the engine first.

Required environment: `RECONGUARD_WEBHOOK_SECRETS_DEFAULT` (ingestion, tenant `default`), `RECONGUARD_JWT_SECRET` (engine, 32+ bytes). Startup fails fast without them.

```bash
./gradlew :reconciliation-engine:bootRun   # 8080, Flyway
./gradlew :ai-diagnostic-worker:bootRun    # 8082
./gradlew :ingestion-service:bootRun       # 8081
```

Health: `curl localhost:8080/actuator/health`, `curl localhost:8082/actuator/health`.

Never run `docker compose down -v` casually: it deletes `pgdata`, `redisdata` and the Ollama model volume.

## 2. Run tests

```bash
./gradlew build
./gradlew :reconciliation-engine:test       # no Docker
./gradlew :ingestion-service:test
./gradlew :ai-diagnostic-worker:test        # needs Docker (Testcontainers)
./gradlew :reconciliation-engine:test --tests "io.reconguard.reconciliation.service.MatchingEngineServiceTest"
```

## 3. Trigger a failure

Send a lone signed `ORDER` leg (curl example in the README). After `reconguard.window.expiry` (5 m) the sweeper (every 60 s) marks it FAILED and publishes to `reconguard.transactions.failures`. To speed it up locally, start the engine with `RECONGUARD_WINDOW_EXPIRY=30s`.

Check the outcome:

```bash
docker exec -it reconguard-postgres psql -U reconguard_admin -d reconguard_db -c \
 "select tenant_id, transaction_id, status from transactions order by 1 desc limit 10;" -c \
 "select transaction_id, status, confidence_score, matched_issue_id from resolution_suggestions order by created_at desc limit 10;"
```

## 4. Inspect Zipkin and Grafana

- Zipkin http://localhost:9411: search service `ingestion-service`, `reconciliation-engine` or `ai-diagnostic-worker`; the trace spans the Kafka hops (`traceparent` is propagated).
- Grafana http://localhost:3000: dashboards from `grafana/dashboards/` (reconciliation overview, AI diagnostics). Prometheus targets: http://localhost:9090/targets.
- Raw metrics: `curl localhost:8082/actuator/prometheus | grep reconguard_ai`. Metric naming: ADR 0013.
- Kafka UI (only with `compose.full.yaml`): http://localhost:8088.

## 5. Dead-letter queue

Records that exhaust retries go to `reconguard.transactions.raw.DLQ`. `DeadLetterConsumer` logs `ALERT [DLQ-RECEIVED]` and stores them in `dead_letter_events`:

```bash
docker exec -it reconguard-postgres psql -U reconguard_admin -d reconguard_db -c \
 "select tenant_id, transaction_id, original_topic, failure_reason, received_at from dead_letter_events order by received_at desc limit 20;"
```

Retries (G3.2) are non-blocking: a failing record moves through `reconguard.transactions.raw-retry-1000`, `-retry-4000`, `-retry-16000` before it reaches the DLQ.

Operate the DLQ with the admin API (JWT with a `tenantId` claim; write calls need `RECON_ADMIN`; every call is scoped to the caller's tenant):

```bash
GET  /api/v1/admin/dead-letters?status=DEAD&page=0&size=50   # list (DEAD, REDRIVEN, DISCARDED)
GET  /api/v1/admin/dead-letters/{id}                          # reason, stack summary, stored payload
POST /api/v1/admin/dead-letters/{id}/redrive                  # republish to the raw topic with message id dlq:<id>
POST /api/v1/admin/dead-letters/{id}/discard                  # keep for audit, stop counting it
```

Fix the cause first, then re-drive. A row without a payload (undeserialisable record) can only be discarded; re-send the source event instead. Depth metric: `reconguard_recon_dlq_depth`; alert `DlqDepthHigh` fires above 10 for 5 minutes.

## 6. Rebuild embeddings

`KnownIssueEmbeddingBootstrap` embeds every `known_issues` row whose `embedding` is NULL at AI worker startup (needs Ollama with `nomic-embed-text`).

```bash
docker exec -it reconguard-postgres psql -U reconguard_admin -d reconguard_db -c "update known_issues set embedding = null;"
# restart the worker
./gradlew :ai-diagnostic-worker:bootRun
```

Rows that cannot be embedded stay NULL and are retried on the next start; similarity search ignores NULL rows. If the dimension check fails at startup, `reconguard.ai.embedding.dimension` does not match the `vector(768)` column (ADR 0018).

## 6b. Reprocessing and backfill (G2.5)

Use when legs were failed or dropped for a reason that is now fixed (config change, late settlement file, outage).

**A. Replay one tenant and time range (preferred, safe to repeat).** As a `RECON_ADMIN` of the tenant:

```bash
curl -X POST http://localhost:8080/api/v1/admin/replays   -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json"   -d '{"from":"2026-03-01T00:00:00Z","to":"2026-03-02T00:00:00Z","replayId":"march-1-fix"}'
```

- Selects the tenant's UNRESOLVED and FAILED legs with event time in `[from, to)` (max 5000 per call; slice larger ranges). `"includeMatched":true` also selects MATCHED legs; they are dropped as duplicates, so it is a no-op that proves nothing changes.
- FAILED legs are reopened as UNRESOLVED with a fresh SLA window, their old failure row and AI suggestion are closed, then every leg is re-published to `reconguard.transactions.raw` with message id `replay:<replayId>:<transactionId>`.
- Idempotency: the engine inbox drops a message id it has seen, and a leg already MATCHED, LATE_MATCHED or FAILED-and-not-reopened is never reset. Repeating the call with the same `replayId` therefore only finishes what a failed call did not publish. A leg that still finds no counterpart fails again at its SLA, and its failure row is reopened.
- A non-2xx answer after a Kafka error says how many legs were published; repeat with the same `replayId`.

**B. Offset reset (events never stored, e.g. rejected before persistence).** Stop the engine consumers, then:

```bash
docker exec reconguard-kafka kafka-consumer-groups --bootstrap-server localhost:9092   --group reconguard-reconciliation-group --topic reconguard.transactions.raw   --reset-offsets --to-datetime 2026-03-01T00:00:00.000 --execute
```

Restart the engine. Events already processed are dropped by the inbox (G1.4); events that failed earlier are processed now. Resets the whole group, so it affects all tenants; prefer A for one tenant. Retention of the raw topic bounds how far back this goes.

## 6c. SLOs and business metrics (G5.5)

| SLO | Objective | Source | Alerts (monitoring/prometheus/alert-rules.yml) |
|---|---|---|---|
| Latency | 99% of events reconciled in < 1s | `reconguard_recon_match_latency_seconds_bucket{le="1.0"}` | `LatencySloFastBurn` (14.4x over 1h and 5m, critical), `LatencySloSlowBurn` (6x over 6h and 30m) |
| AI classification | >= 80% auto-classified | `reconguard_ai_classification_rate` | `AiClassificationSloFastBurn`, `AiClassificationSloSlowBurn` |

Business gauges (engine, `/actuator/prometheus`, refreshed every `reconguard.metrics.business-refresh-ms`, default 30s): `reconguard_recon_amount_at_risk{tenant,currency}` (value of UNRESOLVED + FAILED legs), `reconguard_recon_outbox_lag_seconds`, `reconguard_recon_outbox_pending`. Match rate is `reconguard:match_rate:rate5m`; time to match is `reconguard_recon_leg_age_at_match_seconds`; late matches are `reconguard_recon_matching_outcomes_total{outcome="late_matched"}`. Panels are on the "Reconciliation Overview" dashboard. Per-tenant consumer lag comes from the existing `kafka_consumergroup_lag` (kafka-exporter) alerts.

## 7. Common problems

| Symptom | Cause / fix |
|---|---|
| Ingestion fails to start | webhook secret unset or blank |
| Engine fails to start | `RECONGUARD_JWT_SECRET` missing or under 32 bytes; Postgres not up |
| 401/403 from webhook | missing `X-Signature`, wrong secret, or HMAC computed over a different body than sent |
| 400 `tenant-mismatch` | body `tenantId` differs from `X-Tenant-Id` |
| No AI suggestions | worker not running, Ollama model not pulled, or failure not yet FAILED (wait for window expiry) |
| Kafka send errors on a fresh broker | topics are created by the engine at startup; start it first |
