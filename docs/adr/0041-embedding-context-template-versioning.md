# 0041 Embedding input and template versioning (G4.2)

Status: accepted

## Decision
- The failure context keeps only classification signal: amount band, currency, status, gateway (lower-cased),
  error code, region, redacted failure reason, and a bucketed `Delay Bucket` (`<1m`, `1-5m`, `5-30m`, `30m-2h`,
  `2h-1d`, `>=1d`) in place of the exact "Age Minutes". Raw transaction/order/tenant ids and exact amounts were
  already excluded (D9).
- `FailureContextBuilder.CONTEXT_VERSION` (now 2) is written to `reconciliation_failures.context_version` with every
  embedding. A test pins the exact template text to that constant, so changing the text forces a version bump.
- `KnownIssueEmbeddingBootstrap.TEXT_VERSION` vs `known_issues.context_version`: at startup every known issue whose
  version differs (or has no embedding) is re-embedded. Issues created through the management API default to 1.

## Not done / consequences
- The event contract has no delay-between-legs, amount delta/ratio or payment method, so those inputs are not in
  the template. Adding them needs an optional-field contract change (ADR 0038 gates) and is a follow-up.
- Failure embeddings of an older version are tagged (NULL = v1) but not automatically re-embedded: the original event
  payload is not retained. They age out with retention; G4.6 clustering should filter on the current version.
- Re-embedding of `known_issues` is only run against Postgres; not exercised here (no Docker).
