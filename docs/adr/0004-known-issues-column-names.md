# ADR 0004: `known_issues` column names

- **Status:** Accepted (tenant and threshold columns added by V18, G1.9)
- **Date:** 2026-11-25
- **Source:** DISCREPANCY_REPORT §2; task 0F.20

## Context

The guide had `known_issues(id, title, resolution_template, confidence_threshold)`. The migrations (V4, V7) create:

`issue_id VARCHAR(64) PK`, `pattern_name VARCHAR(128)`, `category VARCHAR(64)`, `description`, `recommended_action TEXT`, `created_at`, `updated_at`, `embedding` (vector, HNSW cosine index).

There is no `confidence_threshold` and no `tenant_id` column.

## Decision

Keep the code column names. Update the guide to match them. V18 (G1.9) adds `tenant_id VARCHAR(64)` (NULL = global issue, otherwise visible only to that tenant) and `confidence_threshold NUMERIC(5,4)` (NULL = default). The vector search returns the tenant's own issues plus global ones.

## Consequences

- The guide's `id`, `title` and `resolution_template` are replaced by `issue_id`, `pattern_name` and `recommended_action`.
- The AI worker's `KnownIssue` entity and vector search query use the current names.
- Per-issue override: `confidence_threshold`, when set, replaces the 0.75 AUTO_CLASSIFIED cutoff for that issue; the AUTO_RESOLVED bar is `max(0.90, override)`, so an override can never lower it. The default set in ADR 0005 applies otherwise.
