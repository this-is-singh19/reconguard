# ADR 0031: Three-way match and settlement file import

- **Status:** Accepted
- **Date:** 2026-11-30
- **Source:** task G2.4

## Context
Order and payment matched, but nothing checked that the money reached the bank. G1.6 already lets SETTLEMENT and FEE legs attach to a matched payment through `match_groups`; there was no way to get settlement data in.

## Decision
- **Import:** `POST /api/v1/webhooks/settlements` (CSV: `reference,orderId,amount,currency,date[,type][,gateway]`) and `POST /api/v1/webhooks/settlements/camt053` (ISO 20022 statement). They sit under `/api/v1/webhooks/**`, so the tenant and HMAC interceptors apply unchanged. CAMT: credit entries are SETTLEMENT, debit entries FEE; reference is `AcctSvcrRef` (else `NtryRef`), order id is `EndToEndId` (else `PmtInfId`), date is `ValDt` (else `BookgDt`). DTDs and external entities are disabled.
- Parsing is all-or-nothing (400 naming the row; nothing published from a half-valid file). Amounts are validated with `Money` (ISO currency, minor-unit precision).
- Each line is published to `reconguard.transactions.raw` as a SETTLEMENT / FEE event, correlation key = order id. Transaction id is `stl-` plus 40 hex chars of SHA-256(tenant|reference); message id is `idempotency-key:transactionId`. Re-importing a file is therefore dropped by the engine inbox.
- **Matching:** unchanged (ADR 0025): settlement legs reduce the payment's residual; the group closes within tolerance.
- **Report:** `GET /api/v1/reconciliations/by-key/{correlationKey}/three-way` returns the state of the order, payment and settlement sides plus legs and group residual, and an overall status: FULLY_RECONCILED, AWAITING_SETTLEMENT, SETTLEMENT_RESIDUAL, FAILED, INCOMPLETE.

## Consequences
- A settlement line that arrives before its payment is MATCHED stays pending and expires (known limitation of ADR 0025); the file can be re-imported with a new idempotency key after the payment matches, because the transaction id then already exists as FAILED and the late-match path (G1.2) does not apply to settlement legs. Operators should import settlements after payments settle.
- Debit entries are all treated as fees; refunds and chargebacks come through the webhook path, not files.
- Single-currency per group: settlement in another currency than the payment does not attach (FX stays out, ADR 0029).
