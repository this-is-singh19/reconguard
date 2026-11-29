package io.reconguard.reconciliation.repository;

import io.reconguard.reconciliation.domain.ReconciliationFailure;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.UUID;

@Repository
public interface ReconciliationFailureRepository extends JpaRepository<ReconciliationFailure, UUID> {
    java.util.Optional<ReconciliationFailure> findByTenantIdAndTransactionId(String tenantId, String transactionId);

    boolean existsByTenantIdAndTransactionId(String tenantId, String transactionId);

    /** G1.2: a late counterpart arrived, so the failure row for the FAILED leg is closed. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE ReconciliationFailure f SET f.resolved = true WHERE f.tenantId = :tenantId AND f.transactionId = :transactionId")
    int markResolved(@Param("tenantId") String tenantId, @Param("transactionId") String transactionId);

    /**
     * G1.2: the AI suggestion for a late-matched failure is obsolete. The table belongs to the AI worker's entity
     * model, so this is a native statement (status is a free VARCHAR, no check constraint).
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = "UPDATE resolution_suggestions SET status = 'OBSOLETE' "
            + "WHERE tenant_id = :tenantId AND transaction_id = :transactionId AND status <> 'OBSOLETE'", nativeQuery = true)
    int obsoleteSuggestion(@Param("tenantId") String tenantId, @Param("transactionId") String transactionId);
}
