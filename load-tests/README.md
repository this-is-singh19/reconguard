# Load tests (E5)

k6 test of `POST /api/v1/webhooks/transactions` (ingestion-service).

## What it does
Constant arrival rate (default 1000 req/s for 5m). Iteration `i` sends event `i`: even `i` is an ORDER, odd `i` is the PAYMENT for the same `orderId` (`ord-<run>-<i/2>`), same amount and currency, timestamps ~ms apart, so reconciliation should produce MATCHED pairs. Each event has a unique `transactionId` and `X-Idempotency-Key`. Body is signed with HMAC-SHA256 (hex) in `X-Signature` (what `HmacSecurityInterceptor` verifies today; ADR 0007's `X-Webhook-Signature: sha256=` is not implemented yet). `messageId` (ADR 0008) does not exist in the code, so it is not sent.

## Prerequisites
- Stack running (ingestion 8081, reconciliation-engine, Kafka, Redis, Postgres).
- Tenant `default` has a webhook secret in compose.full.yaml (`RECONGUARD_WEBHOOK_SECRET_DEFAULT`); `WEBHOOK_SECRET` must equal it.

## Run
```bash
k6 run -e WEBHOOK_SECRET=... -e TENANT_ID=default -e BASE_URL=http://localhost:8081 load-tests/k6/webhook-load.js
# or docker
docker run --rm -i -v "$PWD/load-tests:/load-tests" -w / grafana/k6 run \
  -e WEBHOOK_SECRET=... -e TENANT_ID=default -e BASE_URL=http://host.docker.internal:8081 /load-tests/k6/webhook-load.js
```
Env: `BASE_URL` (default http://localhost:8081), `TENANT_ID` (default `default`), `WEBHOOK_SECRET` (required), `RATE` (1000), `DURATION` (5m), `RUN_ID` (default timestamp).
Summary JSON is written to `load-tests/results/summary-<timestamp>.json` (path is relative to the k6 working directory).

## One-shot wrapper
`WEBHOOK_SECRET=... ./load-tests/run-acceptance.sh` from repo root (uses local k6, else the grafana/k6 image on compose network `NETWORK`, default `reconguard_default`; verify with `docker network ls`). Prints the duplicate-check command to run after consumer lag drains. Paste the numbers into the Results table below.

## Duplicate MATCHED check
Wait for the engine consumer to drain (consumer lag 0), then:
```bash
psql -h localhost -U <user> -d reconguard_db -v tenant=default -f load-tests/sql/duplicate_matched_check.sql
```
Returns one row `duplicate_matched`; expected 0.

## Acceptance criteria
- `http_req_duration` p(99) < 1000 ms
- `http_req_failed` rate < 1%
- `duplicate_matched` = 0 at sustained 1000 events/s for 5 minutes

## Results
| Date | Env | Rate | Duration | p99 (ms) | Failed % | duplicate_matched | Pass |
|------|-----|------|----------|----------|----------|-------------------|------|
| - | - | 1000/s | 5m | NOT RUN | NOT RUN | NOT RUN | NOT RUN |

NOT RUN: requires staging environment.

### Local smoke runs (single laptop, Docker Desktop, compose.full stack) — NOT the acceptance test

These only prove the script works end to end. They are not the 1,000/s / 5 min run.

| Date | Path | Rate | Duration | p50 (ms) | p95 (ms) | Failed % | Notes |
|------|------|------|----------|----------|----------|----------|-------|
| 2026-11-28 | k6 on host via `host.docker.internal` | 20/s | 20s | 214 | 4041 | 1.8 | 30s client timeouts; k6 achieved ~7.8/s |
| 2026-11-28 | k6 on host via `host.docker.internal` | 5/s | 15s | 18 | 30086 | 6.7 | IPv6 resolution stalls on the host path |
| 2026-11-28 | k6 on compose network (`ingestion-service:8081`) | 5/s | 15s | 13 | 1418 | 0 | P99 threshold still crossed (max 2.3 s) |

Duplicate-MATCHED check after the smoke runs: `duplicate_matched = 0`.

Findings: the ingestion path waits synchronously for the Kafka ack on every request (`PUBLISH_WAIT` 20s), so single-broker latency on a laptop sets the floor. The P99 < 1 s target needs a real staging run. Use the compose-network path (or a Linux runner) to avoid the `host.docker.internal` IPv6 stall.
