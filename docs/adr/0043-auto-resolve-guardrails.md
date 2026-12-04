# 0043 Auto-resolve guardrails (G4.4; checklist item ADR-016 with ADR 0040)

Status: accepted

## Decision
- Allow-list (`common` `AutoResolveGuardrails`): only `RETRY`, `EXTEND_WINDOW`, `LINK_DUPLICATE` are safe, reversible
  actions. A known issue's `recommended_action` is mapped by its head (before the colon); FX/adjust/refund/capture/
  payout/ledger actions and anything unrecognised are never auto-applied. A high-score match with such an action is
  downgraded to `AUTO_CLASSIFIED` with `APPROVAL_REQUIRED:` (mandatory human approval for money-moving actions).
- Score gate unchanged: AUTO_RESOLVED needs >= 0.90 and >= the issue's own `confidence_threshold`.
- Tenant opt-in: `autoResolveEnabled` in `tenants.config` (G2.3).
- Dry-run, default on: `reconguard.ai.auto-resolve-dry-run` (true) or per tenant `autoResolveDryRun`. In dry-run the
  suggestion is AUTO_RESOLVED with `auto_applied=false` and a `[DRY-RUN]` reasoning prefix; the failure is not resolved.
  Going live is `autoResolveDryRun=false` for the tenant.
- Audit: the AI worker writes `AUTO_RESOLVE_APPLIED` / `AUTO_RESOLVE_DRY_RUN` to the append-only `audit_log` (G5.3).
- Undo: `POST /api/v1/suggestions/{id}/undo-auto-resolve` (RECON_ADMIN) reopens the failure, sets the suggestion to
  AUTO_CLASSIFIED / `auto_applied=false`, writes `AUTO_RESOLVE_UNDONE`. 409 if it was not auto-applied.

## Consequences
- No Flyway migration was needed. Auto-resolve only flags the failure resolved; it moves no money.
- Audit insert is best-effort in the worker (logged, never blocks classification).
- SQL (undo, audit insert) targets Postgres and is covered by mock-based unit tests only.
