# ADR 0025: Match cardinality, match groups and extended leg types

- **Status:** Accepted
- **Date:** 2026-11-30
- **Source:** task G1.6

## Context
Matching was strictly 1:1 ORDER to PAYMENT. Partial payments, split captures, settlement net of fees and refunds could never match and ended as FAILED.

## Decision
`TransactionEventType` adds `REFUND`, `CHARGEBACK`, `FEE`, `SETTLEMENT`. Table `match_groups` (V16): one group per anchor leg (unique `(tenant_id, anchor_transaction_id)`) with `anchor_amount`, `attached_amount`, `residual_amount`, status `OPEN` | `CLOSED`. `transactions.match_group_id` links legs. A group closes when `|residual| <= max-amount-difference`.

Rules, applied in order (see `MatchingEngineService`, `LegRules`):
1. **1:1** ORDER <-> PAYMENT within tolerance (unchanged).
2. **N:1** two or more pending legs of the opposite side (same currency, within the time window) whose sum equals the incoming leg: one closed group anchored on the incoming leg.
3. **1:N** the incoming leg is smaller than a pending opposite leg: it attaches to a group anchored on the larger leg and is `MATCHED` immediately; the anchor stays `UNRESOLVED` until the residual reaches zero, then becomes `MATCHED`. An attach that exceeds the remaining residual is rejected.
4. **SETTLEMENT, FEE, REFUND, CHARGEBACK** attach to a `MATCHED` PAYMENT of the same correlation key and currency, reducing its residual (e.g. settlement 97 + fee 3 close a payment of 100). No time-window check: these arrive days later.

## Consequences
- An underpayment (payment smaller than the order beyond tolerance) now shows as a `MATCHED` payment plus an `OPEN` group with a residual, and the order fails at its SLA. Before, both legs failed.
- Reversal-type legs that arrive before their payment is `MATCHED` stay pending and expire; they are not retried when the payment later matches. Known limitation.
- Greedy and order-dependent: with several candidates the first fitting one (oldest event timestamp) wins. No optimal subset-sum search.
- Foreign-exchange legs are out of scope (ADR 0020).
