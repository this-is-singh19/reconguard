# ADR 0029: Money value type and FX as of event time

- **Status:** Accepted (refines 0020: FX conversion is available, cross-currency matching is still not done)
- **Date:** 2026-11-30
- **Source:** task G2.2

## Context
Amounts were raw `BigDecimal` plus a free-text currency string. Nothing stopped JPY with two decimals, KWD rounded to two, or arithmetic across currencies.

## Decision
- `common`: `Money(BigDecimal amount, Currency currency)`. The ISO 4217 table and minor-unit exponents come from `java.util.Currency` (JPY 0, USD 2, KWD 3); currencies without a minor unit (XAU, XXX) are rejected. Amounts are held at the minor-unit scale. `Money.of` rejects more precision than the currency allows (no silent rounding of money); `Money.ofRounded` rounds with an explicit `RoundingMode`; conversion rounds HALF_EVEN to the target minor unit. Add/subtract/compare need the same currency. `MonetaryAmount` stays the wire record; `toMoney()` bridges to it, so the Kafka format does not change.
- `FxRate(base, quote, rate, effectiveAt)` and `Money.convert`.
- Engine: table `fx_rates` (V20, global reference data) and `FxRateService`. The rate is resolved **as of the event time**: newest row with `effective_at <= event time` (direct pair, else inverse). Only an event less than 60 s old may use an optional `LiveFxRateSource` bean (cached 60 s per pair); with no source, the table is used. The current time is never applied to an old event.
- Matching compares amounts at minor-unit precision via `Money` (G2.3 change); wire records stay `BigDecimal` + currency.

## Consequences
- No default live rate provider is wired; operators load `fx_rates` rows (API/loader not part of this task).
- Cross-currency matching is still out of scope: legs must share a currency. FX is for reporting and future use.
