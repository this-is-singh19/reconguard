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

Replay: there is **no replay endpoint yet** (planned, G3.4). Manual procedure: fix the cause (bad payload or code), then re-send the original event through the webhook with a new `X-Idempotency-Key`. The engine's own idempotency guard on `(tenant, transactionId)` still protects against double effects.

## 6. Rebuild embeddings

`KnownIssueEmbeddingBootstrap` embeds every `known_issues` row whose `embedding` is NULL at AI worker startup (needs Ollama with `nomic-embed-text`).

```bash
docker exec -it reconguard-postgres psql -U reconguard_admin -d reconguard_db -c "update known_issues set embedding = null;"
# restart the worker
./gradlew :ai-diagnostic-worker:bootRun
```

Rows that cannot be embedded stay NULL and are retried on the next start; similarity search ignores NULL rows. If the dimension check fails at startup, `reconguard.ai.embedding.dimension` does not match the `vector(768)` column (ADR 0018).

## 7. Common problems

| Symptom | Cause / fix |
|---|---|
| Ingestion fails to start | webhook secret unset or blank |
| Engine fails to start | `RECONGUARD_JWT_SECRET` missing or under 32 bytes; Postgres not up |
| 401/403 from webhook | missing `X-Signature`, wrong secret, or HMAC computed over a different body than sent |
| 400 `tenant-mismatch` | body `tenantId` differs from `X-Tenant-Id` |
| No AI suggestions | worker not running, Ollama model not pulled, or failure not yet FAILED (wait for window expiry) |
| Kafka send errors on a fresh broker | topics are created by the engine at startup; start it first |
