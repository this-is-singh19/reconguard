#!/usr/bin/env bash
# G5.10a demo: (1) signed ORDER+PAYMENT pair -> MATCHED, (2) lone leg -> waits for the failure window ->
# prints the resolution_suggestions row. Needs: docker compose stack + ingestion (8081), engine (8080) and
# ai-diagnostic-worker running, curl, openssl. Signing matches event-simulator Hmac (HMAC-SHA256 hex of the body).
#
#   RECONGUARD_WEBHOOK_SECRET=... scripts/demo.sh [tenant]
# Env: INGESTION_URL (http://localhost:8081), PG_CONTAINER (reconguard-postgres), DB_USER, DB_NAME,
#      WAIT_SECONDS (420; failure window is 5m + sweeper interval)
set -euo pipefail

SECRET="${RECONGUARD_WEBHOOK_SECRET:-}"
[ -n "$SECRET" ] || { echo "set RECONGUARD_WEBHOOK_SECRET" >&2; exit 2; }
URL="${INGESTION_URL:-http://localhost:8081}"
TENANT="${1:-demo-tenant}"
PG="${PG_CONTAINER:-reconguard-postgres}"
DB_USER="${DB_USER:-reconguard_admin}"
DB_NAME="${DB_NAME:-reconguard_db}"
WAIT="${WAIT_SECONDS:-420}"
RUN="$(date +%s)"

psql_q() { docker exec -i "$PG" psql -U "$DB_USER" -d "$DB_NAME" -At -c "$1"; }

send() { # id orderId type amount
  local body sig now
  now="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
  body="{\"transactionId\":\"$1\",\"tenantId\":\"$TENANT\",\"orderId\":\"$2\",\"monetaryAmount\":{\"value\":$4,\"currency\":\"USD\"},\"type\":\"$3\",\"timestamp\":\"$now\"}"
  sig="$(printf '%s' "$body" | openssl dgst -sha256 -hmac "$SECRET" -hex | sed 's/^.* //')"
  curl -sS -o /dev/null -w "  $3 $1 -> HTTP %{http_code}\n" -X POST "$URL/api/v1/webhooks/transactions" \
    -H "Content-Type: application/json" -H "X-Tenant-Id: $TENANT" -H "X-Idempotency-Key: $1" \
    -H "X-Signature: $sig" --data-binary "$body"
}

echo "== 1. matched pair (tenant=$TENANT)"
O1="demo-ok-$RUN"
send "$O1-o" "$O1" ORDER 100.00
send "$O1-p" "$O1" PAYMENT 100.00
for _ in $(seq 1 30); do
  M="$(psql_q "SELECT count(*) FROM transactions WHERE tenant_id='$TENANT' AND order_id='$O1' AND status='MATCHED'")"
  [ "$M" = "2" ] && break
  sleep 2
done
echo "  MATCHED legs for $O1: $M (expected 2)"

echo "== 2. lone leg, waiting for the failure window (up to ${WAIT}s)"
O2="demo-lone-$RUN"
send "$O2-o" "$O2" ORDER 250.00
ELAPSED=0
while [ "$ELAPSED" -lt "$WAIT" ]; do
  ST="$(psql_q "SELECT status FROM transactions WHERE tenant_id='$TENANT' AND transaction_id='$O2-o'")"
  ROW="$(psql_q "SELECT suggestion_id, status, confidence_score, matched_issue_id, suggested_action FROM resolution_suggestions WHERE tenant_id='$TENANT' AND transaction_id='$O2-o'")"
  [ -n "$ROW" ] && break
  echo "  t+${ELAPSED}s leg status=${ST:-?}, no suggestion yet"
  sleep 15; ELAPSED=$((ELAPSED + 15))
done
if [ -n "${ROW:-}" ]; then
  echo "== resolution_suggestions row (suggestion_id | status | confidence | issue | action)"
  echo "  $ROW"
else
  echo "no suggestion within ${WAIT}s; check engine sweeper and ai-diagnostic-worker logs" >&2
  exit 1
fi
