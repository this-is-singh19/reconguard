#!/usr/bin/env bash
# E5 acceptance run: 1000 req/s for 5m against ingestion, then duplicate-MATCHED check.
# Usage: WEBHOOK_SECRET=... [TENANT_ID=default] [NETWORK=reconguard_default] ./load-tests/run-acceptance.sh
# Run from repo root with the full stack up (compose.yaml + compose.full.yaml).
set -euo pipefail
: "${WEBHOOK_SECRET:?set WEBHOOK_SECRET (same value as RECONGUARD_WEBHOOK_SECRET_DEFAULT)}"
TENANT_ID="${TENANT_ID:-default}"
RATE="${RATE:-1000}"
DURATION="${DURATION:-5m}"
if command -v k6 >/dev/null 2>&1; then
  k6 run -e WEBHOOK_SECRET="$WEBHOOK_SECRET" -e TENANT_ID="$TENANT_ID" -e RATE="$RATE" -e DURATION="$DURATION" \
    -e BASE_URL="${BASE_URL:-http://localhost:8081}" load-tests/k6/webhook-load.js
else
  # k6 on the compose network avoids the host.docker.internal IPv6 stall seen in smoke runs.
  docker run --rm -i --network "${NETWORK:-reconguard_default}" -v "$PWD/load-tests:/load-tests" -w / grafana/k6 run \
    -e WEBHOOK_SECRET="$WEBHOOK_SECRET" -e TENANT_ID="$TENANT_ID" -e RATE="$RATE" -e DURATION="$DURATION" \
    -e BASE_URL=http://ingestion-service:8081 /load-tests/k6/webhook-load.js
fi
echo "Wait for engine consumer lag = 0 (Kafka UI), then run the duplicate check:"
echo "  psql -h localhost -U <user> -d reconguard_db -v tenant=$TENANT_ID -f load-tests/sql/duplicate_matched_check.sql"
