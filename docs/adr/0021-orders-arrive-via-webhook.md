# ADR 0021: Order events arrive through the webhook (no CDC source)

- **Status:** Accepted
- **Date:** 2026-11-29
- **Source:** task A4.9

## Context
Phase 1 listed a CDC/JDBC source (Debezium or Kafka Connect JDBC) for order events. There is no source orders database in this project.

## Decision
Both legs, `ORDER` and `PAYMENT`, enter through `POST /api/v1/webhooks/transactions` (the `type` field). No Debezium/Kafka Connect, no `orders` source table.

## Consequences
- One ingestion path to secure, test and observe.
- Tenants with an orders database push events themselves. A CDC source could later publish straight to `reconguard.transactions.raw` using the same canonical `TransactionEvent` contract and record key.
