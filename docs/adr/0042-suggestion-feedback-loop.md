# 0042 Suggestion feedback loop and threshold calibration (G4.3)

Status: accepted

## Decision
- Table `suggestion_feedback` (migration V26): one current verdict per (tenant, suggestion): `ACCEPTED`, `REJECTED`
  or `CORRECTED` (+ `corrected_issue_id`), actor from the JWT, timestamp. Resubmitting replaces the verdict.
- Management API (engine, tenant from the token): `POST /api/v1/suggestions/{id}/feedback` (RECON_ADMIN),
  `GET /api/v1/suggestions/feedback/stats` and `GET /api/v1/suggestions/feedback/threshold-proposals` (viewer+).
  A foreign tenant's suggestion is a 404.
- AI worker metrics, refreshed every 60 s from the table: `reconguard.ai.feedback.acceptance.rate{tenant,tier}`,
  `reconguard.ai.feedback.count{tenant,tier}` and `reconguard.ai.auto_resolved.precision{tenant}`. Tiers without
  feedback are NaN, not 0 or 1.
- `ThresholdCalibrationJob` (daily, cron `reconguard.ai.calibration.cron`) runs `ThresholdCalibrator` over
  VECTOR-classified feedback: the lowest cut-off whose population at or above it reaches the target precision
  (0.98 for AUTO_RESOLVED, 0.85 for AUTO_CLASSIFIED) with at least `min-samples` (20). A differing cut-off is stored
  in `threshold_proposals`. Proposals are advisory; nothing changes a live threshold automatically.

## Consequences
- Rule-classified results (ADR 0040) are excluded from calibration (fixed score) but are included in tier stats.
- Feedback is per suggestion, so a re-classified failure (same deterministic suggestion id) keeps its earlier verdict
  until resubmitted.
- The SQL (upsert via ON CONFLICT, joins) targets Postgres and was not executed here (no Docker); the controller,
  service validation, calibrator, metrics and job are unit-tested with mocks.
- Applying a proposal (per-tenant thresholds) is not built; `ResolutionSuggestionBuilder` still uses 0.90/0.75 and the
  per-issue override from G1.9.
