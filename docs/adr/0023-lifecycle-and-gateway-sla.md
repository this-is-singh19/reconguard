# ADR 0023: Leg lifecycle and per-gateway SLA instead of a fixed window

- **Status:** Accepted
- **Date:** 2026-11-30
- **Source:** task G1.2

## Context
A fixed 30 s window plus a +/-120 s timestamp tolerance contradict each other, and real payments (SEPA, ACH, BNPL) settle hours or days later (seeds ISSUE-002, 005, 026 say so).

## Decision
Lifecycle of a leg: `UNRESOLVED` (the PENDING state; the stored name is kept to avoid renaming data and the management API) -> `MATCHED` | `FAILED`; a `FAILED` leg can become `LATE_MATCHED`. `EXPIRED` is the transient moment the sweeper sees `expires_at < now`; it is not stored.

- **SLA per gateway:** table `gateway_profiles(tenant_id, gateway, sla_seconds)` (V13). `LegSlaResolver` returns the profile SLA, else `reconguard.window.expiry`. The SLA is applied once, when a leg is saved: `transactions.expires_at = now + SLA`. The sweeper fails legs whose `expires_at` has passed (legacy rows without it use `created_at < now - default`).
- **Late match:** a leg that finds no pending counterpart looks for a `FAILED` counterpart of the same correlation key within tolerance. If found, both legs become `LATE_MATCHED`, the `reconciliation_failures` row is set `resolved = true` and the AI `resolution_suggestions` row is set to status `OBSOLETE`.
- The +/-120 s timestamp tolerance is a rule on event timestamps (how close the two events are), separate from the SLA (how long we wait).

## Consequences
- No per-payment-method SLA yet: the canonical event has no payment-method field. `gateway` is the only selector.
- A failure event already on the Kafka failures topic when a late match happens can still reach the AI worker and re-create a suggestion; the worker does not check the leg status. Tracked as a follow-up, not fixed here.
- Status `LATE_MATCHED` is new; consumers that list statuses must handle it.
