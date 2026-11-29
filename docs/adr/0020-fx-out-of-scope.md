# ADR 0020: Currency conversion (FX) is out of scope

- **Status:** Accepted (deferred)
- **Date:** 2026-11-29
- **Source:** task A3.13

## Context
The original spec wanted FX normalisation with a cached rate (60 s refresh). Matching currently requires equal currencies (`hasSameCurrency`). No rate provider has been chosen, and rates add a time-dependent input that makes matches non-reproducible.

## Decision
No FX in this project phase. A pair with different currencies never matches; the legs age out to FAILED and go to the AI worker like any other unmatched pair. `FxRateService` is not built.

## Consequences
- Cross-currency settlement cannot be reconciled automatically.
- If revisited: add `FxRateService` (provider interface + cached rate), store the rate used on the match record for auditability, and apply the amount tolerance to converted values. Needs a provider and rate-source decision first.
