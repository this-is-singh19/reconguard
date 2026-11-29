package io.reconguard.ingestion.dto;

import java.math.BigDecimal;
import java.util.Currency;

/** Converts gateway minor-unit amounts (cents, yen, fils) to major units using the ISO 4217 exponent. */
public final class MinorUnits {

    private MinorUnits() {}

    /** 5000 USD minor -> 50.00; 5000 JPY minor -> 5000 (zero-decimal); 5000 KWD minor -> 5.000. */
    public static BigDecimal toMajor(long minor, String currencyCode) {
        int digits;
        try {
            digits = Currency.getInstance(currencyCode.trim().toUpperCase()).getDefaultFractionDigits();
        } catch (IllegalArgumentException | NullPointerException ex) {
            throw new IllegalArgumentException("Unknown currency code: " + currencyCode);
        }
        if (digits < 0) {
            throw new IllegalArgumentException("Currency has no minor unit: " + currencyCode);
        }
        return BigDecimal.valueOf(minor, digits);
    }
}
