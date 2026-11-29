import http from 'k6/http';
import { check } from 'k6';
import { createHMAC } from 'k6/crypto';
import exec from 'k6/execution';

// Config (env). WEBHOOK_SECRET is required.
const BASE_URL = __ENV.BASE_URL || 'http://localhost:8081';
// 'default' is the only tenant with a webhook secret in compose.full.yaml (RECONGUARD_WEBHOOK_SECRETS_DEFAULT)
const TENANT_ID = __ENV.TENANT_ID || 'default';
const WEBHOOK_SECRET = __ENV.WEBHOOK_SECRET;
const RATE = parseInt(__ENV.RATE || '1000', 10);
const DURATION = __ENV.DURATION || '5m';
// Unique per run so reruns do not collide on orderId / transactionId / idempotency key.
const RUN_ID = __ENV.RUN_ID || `${Date.now()}`;

if (!WEBHOOK_SECRET) {
  throw new Error('WEBHOOK_SECRET env var is required');
}

export const options = {
  scenarios: {
    webhook: {
      executor: 'constant-arrival-rate',
      rate: RATE,
      timeUnit: '1s',
      duration: DURATION,
      preAllocatedVUs: Math.max(50, Math.ceil(RATE / 5)),
      maxVUs: Math.max(200, RATE * 2),
    },
  },
  thresholds: {
    http_req_duration: ['p(99)<1000'],
    http_req_failed: ['rate<0.01'],
  },
};

export default function () {
  // Global iteration index across all VUs: even = ORDER leg, odd = PAYMENT leg of the same order.
  const i = exec.scenario.iterationInTest;
  const pair = Math.floor(i / 2);
  const type = i % 2 === 0 ? 'ORDER' : 'PAYMENT';
  const orderId = `ord-${RUN_ID}-${pair}`;
  const transactionId = `tx-${RUN_ID}-${i}`;
  const amount = 10 + (pair % 990) + 0.5; // same for both legs of a pair

  const body = JSON.stringify({
    transactionId,
    tenantId: TENANT_ID,
    orderId,
    monetaryAmount: { value: amount, currency: 'USD' },
    type,
    timestamp: new Date().toISOString(), // both legs sent ~1ms apart, well inside the 120s window
  });

  // k6's Hasher.update() does not return the hasher, so keep a reference and digest separately.
  const hasher = createHMAC('sha256', WEBHOOK_SECRET);
  hasher.update(body);
  const res = http.post(`${BASE_URL}/api/v1/webhooks/transactions`, body, {
    headers: {
      'Content-Type': 'application/json',
      'X-Tenant-Id': TENANT_ID,
      'X-Idempotency-Key': `idem-${RUN_ID}-${i}`,
      'X-Signature': hasher.digest('hex'),
    },
  });

  check(res, { 'status is 2xx': (r) => r.status >= 200 && r.status < 300 });
}

export function handleSummary(data) {
  const ts = new Date().toISOString().replace(/[:.]/g, '-');
  return {
    stdout: textSummary(data),
    [`load-tests/results/summary-${ts}.json`]: JSON.stringify(data, null, 2),
  };
}

function textSummary(data) {
  const d = data.metrics.http_req_duration ? data.metrics.http_req_duration.values : {};
  const f = data.metrics.http_req_failed ? data.metrics.http_req_failed.values : {};
  const r = data.metrics.http_reqs ? data.metrics.http_reqs.values : {};
  return [
    '',
    `requests: ${r.count}  rate: ${r.rate ? r.rate.toFixed(1) : 'n/a'}/s`,
    `http_req_duration p50=${d.med} p95=${d['p(95)']} p99=${d['p(99)']} max=${d.max} (ms)`,
    `http_req_failed rate=${f.rate}`,
    '',
  ].join('\n');
}
