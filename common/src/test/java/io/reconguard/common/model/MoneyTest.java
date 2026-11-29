package io.reconguard.common.model;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MoneyTest {

    @Test
    void scaleFollowsIso4217Exponent() {
        assertThat(Money.of(new BigDecimal("12.5"), "usd").amount().scale()).isEqualTo(2);
        assertThat(Money.of(new BigDecimal("1200"), "JPY").amount().scale()).isZero();
        assertThat(Money.of(new BigDecimal("1.5"), "KWD").amount().scale()).isEqualTo(3);
        assertThat(Money.of(new BigDecimal("12.5000"), "USD").toString()).isEqualTo("12.50 USD");
    }

    @Test
    void rejectsPrecisionBeyondMinorUnitInsteadOfRounding() {
        assertThatThrownBy(() -> Money.of(new BigDecimal("10.005"), "USD")).isInstanceOf(ArithmeticException.class);
        assertThatThrownBy(() -> Money.of(new BigDecimal("10.5"), "JPY")).isInstanceOf(ArithmeticException.class);
        assertThat(Money.ofRounded(new BigDecimal("10.005"), "USD", RoundingMode.HALF_EVEN).amount()).isEqualByComparingTo("10.00");
        assertThat(Money.ofRounded(new BigDecimal("10.015"), "USD", RoundingMode.HALF_EVEN).amount()).isEqualByComparingTo("10.02");
    }

    @Test
    void rejectsUnknownAndMinorlessCurrencies() {
        assertThatThrownBy(() -> Money.of(BigDecimal.ONE, "XYZ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Money.of(BigDecimal.ONE, "XAU")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Money.of(BigDecimal.ONE, " ")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void minorUnitsRoundTrip() {
        assertThat(Money.of(new BigDecimal("12.34"), "USD").minorUnits()).isEqualTo(1234);
        assertThat(Money.ofMinor(1234, "JPY").toString()).isEqualTo("1234 JPY");
        assertThat(Money.ofMinor(1234, "KWD").toString()).isEqualTo("1.234 KWD");
        assertThat(Money.ofMinor(-5, "USD").isNegative()).isTrue();
    }

    @Test
    void arithmeticRequiresSameCurrency() {
        Money a = Money.of(new BigDecimal("10.00"), "USD");
        assertThat(a.plus(Money.of(new BigDecimal("0.01"), "USD")).toString()).isEqualTo("10.01 USD");
        assertThat(a.minus(a).isZero()).isTrue();
        assertThatThrownBy(() -> a.plus(Money.of(BigDecimal.ONE, "EUR"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> a.compareTo(Money.of(BigDecimal.ONE, "EUR"))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void withinTolerance() {
        Money a = Money.of(new BigDecimal("10.00"), "USD");
        assertThat(a.withinTolerance(Money.of(new BigDecimal("10.02"), "USD"), new BigDecimal("0.02"))).isTrue();
        assertThat(a.withinTolerance(Money.of(new BigDecimal("10.03"), "USD"), new BigDecimal("0.02"))).isFalse();
    }

    @Test
    void convertRoundsToTargetMinorUnitHalfEven() {
        FxRate usdJpy = FxRate.of("USD", "JPY", new BigDecimal("150.255"), Instant.parse("2026-01-01T00:00:00Z"));
        assertThat(Money.of(new BigDecimal("10.00"), "USD").convert(usdJpy).toString()).isEqualTo("1503 JPY"); // 1502.55
        FxRate jpyUsd = FxRate.of("JPY", "USD", new BigDecimal("0.0066"), Instant.parse("2026-01-01T00:00:00Z"));
        assertThat(Money.of(new BigDecimal("1503"), "JPY").convert(jpyUsd).toString()).isEqualTo("9.92 USD");
        assertThatThrownBy(() -> Money.of(BigDecimal.TEN, "EUR").convert(usdJpy)).isInstanceOf(IllegalArgumentException.class);
        assertThat(usdJpy.inverse().base().getCurrencyCode()).isEqualTo("JPY");
    }

    @Test
    void monetaryAmountBridge() {
        assertThat(new MonetaryAmount(new BigDecimal("5.0000"), "usd").toMoney().toString()).isEqualTo("5.00 USD");
    }
}
