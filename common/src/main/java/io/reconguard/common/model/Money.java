package io.reconguard.common.model;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Currency;

/**
 * G2.2: an amount in an ISO 4217 currency, always held at the currency's minor-unit scale (USD 2, JPY 0, KWD 3).
 * <ul>
 *   <li>{@link #of} rejects an amount more precise than the minor unit (no silent rounding of money).</li>
 *   <li>{@link #ofRounded} rounds explicitly with the caller's {@link RoundingMode}.</li>
 *   <li>Arithmetic requires the same currency; {@link #convert} is the only way to change currency.</li>
 * </ul>
 * The wire format stays {@link MonetaryAmount}; use {@link MonetaryAmount#toMoney()}.
 */
public record Money(BigDecimal amount, Currency currency) implements Comparable<Money> {

    /** Rounding used by {@link #convert(FxRate)} and the conversion helpers unless stated: banker's rounding. */
    public static final RoundingMode DEFAULT_ROUNDING = RoundingMode.HALF_EVEN;

    public Money {
        if (amount == null || currency == null) {
            throw new IllegalArgumentException("amount and currency are required");
        }
        int digits = exponent(currency);
        BigDecimal stripped = amount.stripTrailingZeros();
        if (stripped.scale() > digits) {
            throw new ArithmeticException("Amount " + amount.toPlainString() + " has more decimals than "
                    + currency.getCurrencyCode() + " allows (" + digits + ")");
        }
        amount = amount.setScale(digits, RoundingMode.UNNECESSARY);
    }

    /** Minor-unit exponent of the currency; pseudo currencies without one (e.g. XAU, XXX) are rejected. */
    public static int exponent(Currency currency) {
        int digits = currency.getDefaultFractionDigits();
        if (digits < 0) {
            throw new IllegalArgumentException("Currency has no minor unit: " + currency.getCurrencyCode());
        }
        return digits;
    }

    public static Currency currency(String code) {
        if (code == null || code.isBlank()) {
            throw new IllegalArgumentException("Currency code is required");
        }
        try {
            return Currency.getInstance(code.strip().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Unknown ISO 4217 currency code: " + code, e);
        }
    }

    public static Money of(BigDecimal amount, String currencyCode) {
        return new Money(amount, currency(currencyCode));
    }

    public static Money ofRounded(BigDecimal amount, String currencyCode, RoundingMode mode) {
        Currency c = currency(currencyCode);
        return new Money(amount.setScale(exponent(c), mode), c);
    }

    /** From an integer count of minor units (cents, yen, fils). */
    public static Money ofMinor(long minorUnits, String currencyCode) {
        Currency c = currency(currencyCode);
        return new Money(BigDecimal.valueOf(minorUnits, exponent(c)), c);
    }

    public static Money zero(String currencyCode) {
        return ofMinor(0, currencyCode);
    }

    /** Amount as an integer count of minor units. */
    public long minorUnits() {
        return amount.movePointRight(amount.scale()).longValueExact();
    }

    public String currencyCode() {
        return currency.getCurrencyCode();
    }

    public Money plus(Money other) {
        requireSameCurrency(other);
        return new Money(amount.add(other.amount), currency);
    }

    public Money minus(Money other) {
        requireSameCurrency(other);
        return new Money(amount.subtract(other.amount), currency);
    }

    public Money negate() {
        return new Money(amount.negate(), currency);
    }

    public Money abs() {
        return new Money(amount.abs(), currency);
    }

    public boolean isZero() {
        return amount.signum() == 0;
    }

    public boolean isNegative() {
        return amount.signum() < 0;
    }

    /** True when {@code |this - other| <= tolerance}; tolerance is in major units of this currency. */
    public boolean withinTolerance(Money other, BigDecimal tolerance) {
        requireSameCurrency(other);
        return amount.subtract(other.amount).abs().compareTo(tolerance) <= 0;
    }

    /** Converts with the given rate, rounding half-even to the target minor unit. */
    public Money convert(FxRate rate) {
        return convert(rate, DEFAULT_ROUNDING);
    }

    public Money convert(FxRate rate, RoundingMode mode) {
        if (!rate.base().equals(currency)) {
            throw new IllegalArgumentException("Rate " + rate.base() + "/" + rate.quote() + " does not apply to " + currency);
        }
        BigDecimal converted = amount.multiply(rate.rate());
        return new Money(converted.setScale(exponent(rate.quote()), mode), rate.quote());
    }

    @Override
    public int compareTo(Money other) {
        requireSameCurrency(other);
        return amount.compareTo(other.amount);
    }

    private void requireSameCurrency(Money other) {
        if (!currency.equals(other.currency)) {
            throw new IllegalArgumentException("Currency mismatch: " + currency + " vs " + other.currency);
        }
    }

    @Override
    public String toString() {
        return amount.toPlainString() + " " + currency.getCurrencyCode();
    }
}
