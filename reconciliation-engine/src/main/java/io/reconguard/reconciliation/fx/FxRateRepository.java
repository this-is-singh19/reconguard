package io.reconguard.reconciliation.fx;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Optional;

@Repository
public interface FxRateRepository extends JpaRepository<FxRateRecord, Long> {

    /** Newest rate effective at or before asOf. */
    Optional<FxRateRecord> findFirstByBaseCurrencyAndQuoteCurrencyAndEffectiveAtLessThanEqualOrderByEffectiveAtDesc(
            String baseCurrency, String quoteCurrency, Instant asOf);
}
