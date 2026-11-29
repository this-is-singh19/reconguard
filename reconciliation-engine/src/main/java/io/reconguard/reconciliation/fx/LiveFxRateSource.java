package io.reconguard.reconciliation.fx;

import java.math.BigDecimal;
import java.util.Currency;
import java.util.Optional;

/** G2.2: optional provider of the current market rate. No default implementation; supply a bean to enable it. */
public interface LiveFxRateSource {
    Optional<BigDecimal> currentRate(Currency base, Currency quote);
}
