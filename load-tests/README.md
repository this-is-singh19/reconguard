# Load tests (E5)

k6 test of `POST /api/v1/webhooks/transactions` (ingestion-service).

## What it does
Constant arrival rate (default 1000 req/s for 5m). Iteration `i` sends event `i`: even `i` is an ORDER, odd `i` is the PAYMENT for the same `orderId` (`ord-<run>-<i/2>`), same amount and currency, timestamps ~ms apart, so reconciliation should produce MATCHED pairs. Each event has a unique `transactionId` and `X-Idempotency-Key`. Body is signed with HMAC-SHA256 (hex) in `X-Signature` (what `HmacSecurityInterceptor` verifies today; ADR 0007's `X-Webhook-Signature: sha256=` is not implemented yet). `messageId` (ADR 0008) does not exist in the code, so it is not sent.

## Prerequisites
- Stack running (ingestion 8081, reconciliation-engine, Kafka, Redis, Postgres).
- Tenant exists in `tenants` table; ingestion secret for the tenant equals `WEBHOOK_SECRET`.

## Run
```bash
k6 run -e WEBHOOK_SECRET=... -e TENANT_ID=tenant-load -e BASE_URL=http://localhost:8081 load-tests/k6/webhook-load.js
# or docker
docker run --rm -i -v "$PWD/load-tests:/load-tests" -w / grafana/k6 run \
  -e WEBHOOK_SECRET=... -e TENANT_ID=tenant-load -e BASE_URL=http://host.docker.internal:8081 /load-tests/k6/webhook-load.js
```
Env: `BASE_URL` (default http://localhost:8081), `TENANT_ID` (default tenant-load), `WEBHOOK_SECRET` (required), `RATE` (1000), `DURATION` (5m), `RUN_ID` (default timestamp).
Summary JSON is written to `load-tests/results/summary-<timestamp>.json` (path is relative to the k6 working directory).

## Duplicate MATCHED check
Wait for the engine consumer to drain (consumer lag 0), then:
```bash
psql -h localhost -U <user> -d reconguard_db -v tenant=tenant-load -f load-tests/sql/duplicate_matched_check.sql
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
