package io.reconguard.reconciliation.repository;

import io.reconguard.reconciliation.domain.TransactionRecord;
import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;

@Repository
public interface TransactionRepository extends JpaRepository<TransactionRecord, String>, JpaSpecificationExecutor<TransactionRecord> {

    /** D2: per-status counts for one tenant (management summary). Rows are [status, count]. */
    @Query("SELECT t.status, COUNT(t) FROM TransactionRecord t WHERE t.tenantId = :tenantId GROUP BY t.status")
    List<Object[]> countByStatusForTenant(@Param("tenantId") String tenantId);

    /** G5.5: value still open (UNRESOLVED or FAILED) per tenant and currency. Rows are [tenantId, currency, sum]. */
    @Query("SELECT t.tenantId, t.currency, SUM(t.amount) FROM TransactionRecord t "
            + "WHERE t.status IN ('UNRESOLVED','FAILED') GROUP BY t.tenantId, t.currency")
    List<Object[]> amountAtRisk();

    java.util.Optional<TransactionRecord> findByIdAndTenantId(String id, String tenantId);

    /** Tenant-scoped existence check: a transaction id is only "seen" for the tenant that sent it (A3.12). */
    boolean existsByIdAndTenantId(String id, String tenantId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
UPDATE TransactionRecord t
SET
    t.status = 'MATCHED',
    t.matchedWithTransactionId = :matchedWithTransactionId,
    t.updatedAt = :updatedAt
WHERE
    t.id = :targetId
    AND t.tenantId = :tenantId
    AND t.status = 'UNRESOLVED'
""")
    int linkAndMatch(
            @Param("targetId") String targetId,
            @Param("matchedWithTransactionId") String matchedWithTransactionId,
            @Param("tenantId") String tenantId,
            @Param("updatedAt") Instant updatedAt
    );

    /**
     * PC.1: rows are locked (FOR UPDATE SKIP LOCKED) so two sweeper instances never pick the same leg and a leg
     * being matched concurrently is skipped. Must run inside a transaction.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "-2"))
    @Query("SELECT t FROM TransactionRecord t WHERE t.status = 'UNRESOLVED' AND "
            + "((t.expiresAt IS NOT NULL AND t.expiresAt < :now) OR (t.expiresAt IS NULL AND t.createdAt < :legacyCutoff))")
    List<TransactionRecord> findStaleUnresolved(@Param("now") Instant now, @Param("legacyCutoff") Instant legacyCutoff);

    /** G1.2: FAILED legs of a correlation key, candidates for a late match. */
    @Query("SELECT t FROM TransactionRecord t WHERE t.tenantId = :tenantId AND t.status = 'FAILED' "
            + "AND COALESCE(t.correlationKey, t.orderId) = :key AND t.type IN :types ORDER BY t.eventTimestamp ASC")
    List<TransactionRecord> findFailedByCorrelation(@Param("tenantId") String tenantId, @Param("key") String key,
                                                    @Param("types") java.util.Collection<String> types);

    /** G1.6: anchor candidates (any of the given statuses) of a correlation key. */
    @Query("SELECT t FROM TransactionRecord t WHERE t.tenantId = :tenantId AND t.status IN :statuses "
            + "AND COALESCE(t.correlationKey, t.orderId) = :key AND t.type IN :types ORDER BY t.eventTimestamp ASC")
    List<TransactionRecord> findAnchors(@Param("tenantId") String tenantId, @Param("key") String key,
                                        @Param("types") java.util.Collection<String> types,
                                        @Param("statuses") java.util.Collection<String> statuses);

    /** G1.2: a FAILED leg closed by a late counterpart. Status-guarded; returns rows changed. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
UPDATE TransactionRecord t
SET t.status = 'LATE_MATCHED', t.matchedWithTransactionId = :matchedWith, t.updatedAt = :updatedAt
WHERE t.id = :targetId AND t.tenantId = :tenantId AND t.status = 'FAILED'
""")
    int linkLateMatch(@Param("targetId") String targetId, @Param("matchedWith") String matchedWith,
                      @Param("tenantId") String tenantId, @Param("updatedAt") Instant updatedAt);

    /** G1.6: a pending leg consumed into a match group. Status-guarded; returns rows changed. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
UPDATE TransactionRecord t
SET t.status = 'MATCHED', t.matchedWithTransactionId = :matchedWith, t.matchGroupId = :groupId, t.updatedAt = :updatedAt
WHERE t.id = :targetId AND t.tenantId = :tenantId AND t.status = 'UNRESOLVED'
""")
    int linkToGroup(@Param("targetId") String targetId, @Param("matchedWith") String matchedWith,
                    @Param("groupId") java.util.UUID groupId, @Param("tenantId") String tenantId,
                    @Param("updatedAt") Instant updatedAt);

    /**
     * Status-guarded transition (A3.7): only rows still UNRESOLVED move to FAILED, so a leg matched
     * concurrently is not failed. Tenant-scoped (A3.12): ids of another tenant are never touched. Returns the number of rows actually transitioned.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE TransactionRecord t SET t.status = 'FAILED' WHERE t.id IN :ids AND t.tenantId = :tenantId "
            + "AND t.status = 'UNRESOLVED'")
    int markAsFailed(@Param("ids") List<String> ids, @Param("tenantId") String tenantId);

    /** G2.4: every leg of one correlation key, oldest first. */
    @Query("SELECT t FROM TransactionRecord t WHERE t.tenantId = :tenantId "
            + "AND COALESCE(t.correlationKey, t.orderId) = :key ORDER BY t.eventTimestamp ASC")
    List<TransactionRecord> findByCorrelation(@Param("tenantId") String tenantId, @Param("key") String key);

    /** G2.5: legs of a tenant in an event-time range, filtered by status, oldest first. */
    @Query("SELECT t FROM TransactionRecord t WHERE t.tenantId = :tenantId AND t.eventTimestamp >= :from "
            + "AND t.eventTimestamp < :to AND t.status IN :statuses ORDER BY t.eventTimestamp ASC, t.id ASC")
    List<TransactionRecord> findForReplay(@Param("tenantId") String tenantId, @Param("from") Instant from,
                                          @Param("to") Instant to, @Param("statuses") java.util.Collection<String> statuses,
                                          org.springframework.data.domain.Pageable page);

    /** G2.5: a FAILED leg given another window. Status-guarded; returns rows changed. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE TransactionRecord t SET t.status = 'UNRESOLVED', t.expiresAt = :expiresAt, t.updatedAt = :updatedAt "
            + "WHERE t.id = :id AND t.tenantId = :tenantId AND t.status = 'FAILED'")
    int reopenFailed(@Param("id") String id, @Param("tenantId") String tenantId,
                     @Param("expiresAt") Instant expiresAt, @Param("updatedAt") Instant updatedAt);

    /** G5.8: streamed (cursor) tenant export; caller must be inside a read-only transaction and close the stream. */
    @QueryHints(@QueryHint(name = "org.hibernate.fetchSize", value = "500"))
    @Query("SELECT t FROM TransactionRecord t WHERE t.tenantId = :tenantId AND (:status IS NULL OR t.status = :status) "
            + "AND t.eventTimestamp >= COALESCE(:from, t.eventTimestamp) AND t.eventTimestamp <= COALESCE(:to, t.eventTimestamp) "
            + "ORDER BY t.eventTimestamp ASC, t.id ASC")
    java.util.stream.Stream<TransactionRecord> streamForExport(@Param("tenantId") String tenantId,
                                                               @Param("status") String status,
                                                               @Param("from") Instant from, @Param("to") Instant to);

    /** G5.8: per-tenant status counts of legs by event time in [from, to). Rows are [tenantId, status, count]. */
    @Query("SELECT t.tenantId, t.status, COUNT(t) FROM TransactionRecord t WHERE t.eventTimestamp >= :from "
            + "AND t.eventTimestamp < :to GROUP BY t.tenantId, t.status")
    List<Object[]> countByTenantAndStatusBetween(@Param("from") Instant from, @Param("to") Instant to);
}
