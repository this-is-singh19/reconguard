package io.reconguard.reconciliation.fx;

import io.reconguard.common.model.FxRate;
import io.reconguard.common.model.Money;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Currency;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * G2.2: FX rate resolved as of the event time.
 * <ul>
 *   <li>An event older than {@link #LIVE_WINDOW} uses the historical table: newest row with effective_at at or before
 *       the event time, direct pair first, then the inverse pair.</li>
 *   <li>An event inside the window (effectively current) may use the live source, cached for 60 s per pair. Without a
 *       {@link LiveFxRateSource}, or if it has no rate, the table is used.</li>
 * </ul>
 * The current time is never used for an old event: re-processing a month-old payment yields the rate of that day.
 */
@Service
public class FxRateService {

    public static final Duration LIVE_WINDOW = Duration.ofSeconds(60);
    public static final Duration LIVE_CACHE_TTL = Duration.ofSeconds(60);

    private record Cached(FxRate rate, Instant fetchedAt) {
    }

    private final FxRateRepository repository;
    private final LiveFxRateSource liveSource;
    private final Clock clock;
    private final Map<String, Cached> liveCache = new ConcurrentHashMap<>();

    @Autowired
    public FxRateService(FxRateRepository repository, @Autowired(required = false) LiveFxRateSource liveSource) {
        this(repository, liveSource, Clock.systemUTC());
    }

    FxRateService(FxRateRepository repository, LiveFxRateSource liveSource, Clock clock) {
        this.repository = repository;
        this.liveSource = liveSource;
        this.clock = clock;
    }

    public Optional<FxRate> rateAsOf(Currency base, Currency quote, Instant asOf) {
        if (base.equals(quote)) {
            return Optional.of(new FxRate(base, quote, BigDecimal.ONE, asOf));
        }
        Instant now = clock.instant();
        if (liveSource != null && asOf.isAfter(now.minus(LIVE_WINDOW))) {
            Optional<FxRate> live = liveRate(base, quote, now);
            if (live.isPresent()) {
                return live;
            }
        }
        return historical(base, quote, asOf);
    }

    /** Converts money to the quote currency using the rate valid at asOf. */
    public Money convert(Money money, String quote, Instant asOf) {
        Currency target = Money.currency(quote);
        FxRate rate = rateAsOf(money.currency(), target, asOf).orElseThrow(() -> new FxRateUnavailableException(
                "No FX rate " + money.currencyCode() + "/" + target.getCurrencyCode() + " at or before " + asOf));
        return money.convert(rate);
    }

    private Optional<FxRate> liveRate(Currency base, Currency quote, Instant now) {
        String key = base.getCurrencyCode() + "/" + quote.getCurrencyCode();
        Cached cached = liveCache.get(key);
        if (cached != null && Duration.between(cached.fetchedAt(), now).compareTo(LIVE_CACHE_TTL) < 0) {
            return Optional.of(cached.rate());
        }
        Optional<FxRate> fresh = liveSource.currentRate(base, quote).filter(r -> r.signum() > 0)
                .map(r -> new FxRate(base, quote, r, now));
        fresh.ifPresent(r -> liveCache.put(key, new Cached(r, now)));
        return fresh;
    }

    private Optional<FxRate> historical(Currency base, Currency quote, Instant asOf) {
        Optional<FxRate> direct = repository
                .findFirstByBaseCurrencyAndQuoteCurrencyAndEffectiveAtLessThanEqualOrderByEffectiveAtDesc(
                        base.getCurrencyCode(), quote.getCurrencyCode(), asOf)
                .map(r -> new FxRate(base, quote, r.getRate(), r.getEffectiveAt()));
        Optional<FxRate> inverse = repository
                .findFirstByBaseCurrencyAndQuoteCurrencyAndEffectiveAtLessThanEqualOrderByEffectiveAtDesc(
                        quote.getCurrencyCode(), base.getCurrencyCode(), asOf)
                .map(r -> new FxRate(quote, base, r.getRate(), r.getEffectiveAt()).inverse());
        // both exist: the one effective later is closer to the event
        if (direct.isPresent() && inverse.isPresent()) {
            return direct.get().effectiveAt().isBefore(inverse.get().effectiveAt()) ? inverse : direct;
        }
        return direct.isPresent() ? direct : inverse;
    }
}
