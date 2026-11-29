package io.reconguard.reconciliation.repository;

import io.reconguard.reconciliation.domain.PendingLeg;
import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

@Repository
public interface PendingLegRepository extends JpaRepository<PendingLeg, String> {

    /**
     * Pending legs of the given types for one correlation key, locked with FOR UPDATE SKIP LOCKED so a concurrent
     * matcher or sweeper never takes the same leg twice. Must run inside a transaction.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "-2"))
    @Query("SELECT p FROM PendingLeg p WHERE p.tenantId = :tenantId AND p.correlationKey = :key "
            + "AND p.legType IN :types ORDER BY p.eventTimestamp ASC")
    List<PendingLeg> lockCounterparts(@Param("tenantId") String tenantId, @Param("key") String key,
                                      @Param("types") Collection<String> types);

    /** Claims a pending leg. Returns 1 if this caller removed it, 0 if someone else already did. */
    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM PendingLeg p WHERE p.transactionId = :transactionId AND p.tenantId = :tenantId")
    int claim(@Param("transactionId") String transactionId, @Param("tenantId") String tenantId);

    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM PendingLeg p WHERE p.transactionId IN :ids")
    int deleteAllByTransactionIds(@Param("ids") Collection<String> ids);
}
