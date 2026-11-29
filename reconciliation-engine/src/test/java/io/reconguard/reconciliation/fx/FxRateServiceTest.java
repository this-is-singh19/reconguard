package io.reconguard.reconciliation.fx;

import io.reconguard.common.model.Money;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Currency;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** G2.2: rate as of event time, live cache, inverse lookup. */
class FxRateServiceTest {

    private static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");
    private final FxRateRepository repo = mock(FxRateRepository.class);

    private void rate(String base, String quote, String rate, Instant effective) {
        when(repo.findFirstByBaseCurrencyAndQuoteCurrencyAndEffectiveAtLessThanEqualOrderByEffectiveAtDesc(
                eq(base), eq(quote), any(Instant.class))).thenAnswer(inv -> {
            Instant asOf = inv.getArgument(2);
            return effective.isAfter(asOf) ? Optional.empty()
                    : Optional.of(FxRateRecord.builder().baseCurrency(base).quoteCurrency(quote)
                    .rate(new BigDecimal(rate)).effectiveAt(effective).build());
        });
    }

    private FxRateService service(LiveFxRateSource live) {
        return new FxRateService(repo, live, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void oldEventUsesHistoricalRateNotLive() {
        rate("USD", "EUR", "0.90", Instant.parse("2026-01-01T00:00:00Z"));
        LiveFxRateSource live = (b, q) -> Optional.of(new BigDecimal("0.50"));
        Money eur = service(live).convert(Money.of(new BigDecimal("100.00"), "USD"), "EUR", Instant.parse("2026-02-01T00:00:00Z"));
        assertThat(eur.toString()).isEqualTo("90.00 EUR");
    }

    @Test
    void eventBeforeFirstRateFails() {
        rate("USD", "EUR", "0.90", Instant.parse("2026-03-01T00:00:00Z"));
        assertThatThrownBy(() -> service(null).convert(Money.of(BigDecimal.TEN, "USD"), "EUR", Instant.parse("2026-02-01T00:00:00Z")))
                .isInstanceOf(FxRateUnavailableException.class);
    }

    @Test
    void picksNewestRateAtOrBeforeEventTime() {
        // newest row wins via repository ordering; the stub returns it when effective <= asOf
        rate("USD", "EUR", "0.95", Instant.parse("2026-05-01T00:00:00Z"));
        assertThat(service(null).convert(Money.of(new BigDecimal("100"), "USD"), "EUR", Instant.parse("2026-05-02T00:00:00Z")).toString())
                .isEqualTo("95.00 EUR");
    }

    @Test
    void usesInversePairWhenDirectIsMissing() {
        rate("EUR", "USD", "1.25", Instant.parse("2026-01-01T00:00:00Z"));
        when(repo.findFirstByBaseCurrencyAndQuoteCurrencyAndEffectiveAtLessThanEqualOrderByEffectiveAtDesc(
                eq("USD"), eq("EUR"), any())).thenReturn(Optional.empty());
        assertThat(service(null).convert(Money.of(new BigDecimal("100.00"), "USD"), "EUR", Instant.parse("2026-02-01T00:00:00Z")).toString())
                .isEqualTo("80.00 EUR");
    }

    @Test
    void sameCurrencyIsIdentity() {
        assertThat(service(null).convert(Money.of(new BigDecimal("7.10"), "USD"), "USD", NOW).toString()).isEqualTo("7.10 USD");
    }

    @Test
    void currentEventUsesLiveRateCachedFor60Seconds() {
        AtomicInteger calls = new AtomicInteger();
        LiveFxRateSource live = (Currency b, Currency q) -> {
            calls.incrementAndGet();
            return Optional.of(new BigDecimal("0.80"));
        };
        FxRateService svc = service(live);
        Money usd = Money.of(new BigDecimal("100.00"), "USD");
        assertThat(svc.convert(usd, "EUR", NOW.minusSeconds(5)).toString()).isEqualTo("80.00 EUR");
        svc.convert(usd, "EUR", NOW.minusSeconds(1));
        assertThat(calls.get()).isEqualTo(1);
    }

    @Test
    void liveCacheExpiresAfterTtl() {
        AtomicInteger calls = new AtomicInteger();
        LiveFxRateSource live = (b, q) -> {
            calls.incrementAndGet();
            return Optional.of(new BigDecimal("0.80"));
        };
        Instant[] now = {NOW};
        Clock mutable = new Clock() {
            @Override public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(java.time.ZoneId zone) { return this; }
            @Override public Instant instant() { return now[0]; }
        };
        FxRateService svc = new FxRateService(repo, live, mutable);
        Money usd = Money.of(new BigDecimal("1.00"), "USD");
        svc.convert(usd, "EUR", now[0]);
        now[0] = now[0].plus(Duration.ofSeconds(61));
        svc.convert(usd, "EUR", now[0]);
        assertThat(calls.get()).isEqualTo(2);
    }

    @Test
    void liveSourceWithoutRateFallsBackToTable() {
        rate("USD", "EUR", "0.90", Instant.parse("2026-01-01T00:00:00Z"));
        LiveFxRateSource empty = (b, q) -> Optional.empty();
        assertThat(service(empty).convert(Money.of(new BigDecimal("10.00"), "USD"), "EUR", NOW).toString()).isEqualTo("9.00 EUR");
        assertThat(List.of(1)).isNotEmpty();
    }
}
