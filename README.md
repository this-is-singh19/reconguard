# ReconGuard

Multi-tenant financial reconciliation. Order and payment events arrive by signed webhook, are paired within tolerance windows, and pairs that never match are classified by an AI worker using vector similarity against known issues (pgvector).

Java 21, Spring Boot 3.5.x, Kafka (KRaft), Redis, Postgres + pgvector, Ollama (`nomic-embed-text`), Spring AI.

## Architecture

```
 client --POST /api/v1/webhooks/transactions (HMAC, X-Tenant-Id, X-Idempotency-Key)--> ingestion-service :8081
        Redis SETNX dedup (24h) --> Kafka reconguard.transactions.raw  (key tenantId:orderId)
                                                  |
                                                  v
 reconciliation-engine :8080  --  Redis window buffer (35 s) / Postgres UNRESOLVED legs
        match: opposite ORDER/PAYMENT, same currency, |amount| <= 0.02, |time| <= 120 s
        no match after 5 min (sweeper) --> FAILED --> Kafka reconguard.transactions.failures
        poison records ----------------------------> reconguard.transactions.raw.DLQ --> dead_letter_events
                                                  |
                                                  v
 ai-diagnostic-worker :8082 -- embed (Ollama) -- pgvector top-K over known_issues
        >=0.90 AUTO_RESOLVED, >=0.75 AUTO_CLASSIFIED, else NEEDS_REVIEW --> resolution_suggestions
```

Modules: `common`, `ingestion-service`, `reconciliation-engine` (owns all Flyway migrations), `ai-diagnostic-worker`, `e2e-tests`. Decisions and current status: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) and [docs/adr](docs/adr/README.md). Operations: [docs/RUNBOOK.md](docs/RUNBOOK.md).

## Quick start

Prerequisites: JDK 21, Docker.

```bash
docker compose up -d                                             # Postgres, Redis, Kafka, Ollama, Zipkin, Prometheus, Grafana
docker exec -it reconguard-ollama ollama pull nomic-embed-text   # model the AI worker needs

export RECONGUARD_WEBHOOK_SECRETS_DEFAULT=change-me-webhook-secret       # tenant "default"
export RECONGUARD_JWT_SECRET=change-me-at-least-32-bytes-long-secret     # engine management API

./gradlew :reconciliation-engine:bootRun     # 8080, runs Flyway migrations (start first)
./gradlew :ai-diagnostic-worker:bootRun      # 8082
./gradlew :ingestion-service:bootRun         # 8081
```

(PowerShell: `$env:NAME = "value"` and `.\gradlew.bat`.) Startup fails if the webhook secret or JWT secret is missing.

Optional Keycloak IdP (G5.4): `docker compose --profile idp up -d keycloak`, then run the engine with `SPRING_PROFILES_ACTIVE=keycloak` (no JWT secret needed). See [ADR 0045](docs/adr/0045-keycloak-identity-provider.md).

Whole stack in containers: `RECONGUARD_WEBHOOK_SECRET_DEFAULT=... docker compose -f compose.yaml -f compose.full.yaml up -d --build` (see header of `compose.full.yaml`).

## Send a signed event

The signature is lowercase hex HMAC-SHA256 of the raw request body, sent in `X-Signature`. The secret is the one configured for the tenant sent in `X-Tenant-Id`.

```bash
SECRET=$RECONGUARD_WEBHOOK_SECRETS_DEFAULT
BODY='{"transactionId":"tx-1","tenantId":"default","orderId":"ord-1","monetaryAmount":{"value":100.00,"currency":"USD"},"type":"ORDER","timestamp":"2026-01-01T10:00:00Z"}'
SIG=$(printf '%s' "$BODY" | openssl dgst -sha256 -hmac "$SECRET" -hex | sed 's/^.* //')

curl -i -X POST http://localhost:8081/api/v1/webhooks/transactions \
  -H "Content-Type: application/json" \
  -H "X-Tenant-Id: default" \
  -H "X-Idempotency-Key: demo-1" \
  -H "X-Signature: $SIG" \
  -d "$BODY"
```

Expect `202` with `"status":"ACCEPTED"`. Repeating the same `X-Idempotency-Key` replays the first response with `"duplicate":true`. Errors are `application/problem+json` (missing/invalid signature 401/403, tenant mismatch 400).

## Demo: force an unmatched transaction and see the AI suggestion

1. Send one `ORDER` leg as above (`orderId` `ord-1`) and do not send the matching `PAYMENT`.
2. Wait for the window to expire: legs older than `reconguard.window.expiry` (5 m) are marked FAILED by the sweeper (runs every 60 s) and a failure event is published.
3. The AI worker consumes it. Read the result:

```bash
docker exec -it reconguard-postgres psql -U reconguard_admin -d reconguard_db \
  -c "select transaction_id, status, confidence_score, matched_issue_id, suggested_action from resolution_suggestions order by created_at desc limit 5;"
```

To see a matched pair instead, send a `PAYMENT` with the same `orderId`, currency, amount within 0.02 and timestamp within 120 s of the order.

## Tests

```bash
./gradlew build                                   # all modules, includes e2e and JaCoCo gate
./gradlew :reconciliation-engine:test             # H2 + embedded Kafka, no Docker
./gradlew :ingestion-service:test
./gradlew :ai-diagnostic-worker:test              # Testcontainers, Docker must be running
```

## Observability

| What | Where |
|---|---|
| Traces | Zipkin http://localhost:9411 |
| Dashboards | Grafana http://localhost:3000 (anonymous viewer), JSON in `grafana/dashboards/` |
| Metrics | Prometheus http://localhost:9090; AI worker `http://localhost:8082/actuator/prometheus` |
| Kafka UI | http://localhost:8088 (only with `compose.full.yaml`) |

Load test: [load-tests/README.md](load-tests/README.md).

## Scope notes

Not in scope: FX conversion ([ADR 0020](docs/adr/0020-fx-out-of-scope.md)), CDC order source ([ADR 0021](docs/adr/0021-orders-arrive-via-webhook.md)). Planned items are tracked in the architecture status page.
