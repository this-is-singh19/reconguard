package io.reconguard.common.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Currency;

/** G2.2: 1 unit of {@code base} equals {@code rate} units of {@code quote}, valid from {@code effectiveAt}. */
public record FxRate(Currency base, Currency quote, BigDecimal rate, Instant effectiveAt) {

    public FxRate {
        if (base == null || quote == null || rate == null || effectiveAt == null) {
            throw new IllegalArgumentException("base, quote, rate and effectiveAt are required");
        }
        if (rate.signum() <= 0) {
            throw new IllegalArgumentException("FX rate must be positive");
        }
    }

    public static FxRate of(String base, String quote, BigDecimal rate, Instant effectiveAt) {
        return new FxRate(Money.currency(base), Money.currency(quote), rate, effectiveAt);
    }

    /** The reverse rate (1 / rate), 12 significant decimals. */
    public FxRate inverse() {
        return new FxRate(quote, base, BigDecimal.ONE.divide(rate, 12, java.math.RoundingMode.HALF_EVEN), effectiveAt);
    }
}
