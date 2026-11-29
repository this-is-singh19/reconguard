package io.reconguard.reconciliation.repository;

import io.reconguard.reconciliation.domain.MatchGroup;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface MatchGroupRepository extends JpaRepository<MatchGroup, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<MatchGroup> findByTenantIdAndAnchorTransactionId(String tenantId, String anchorTransactionId);

    List<MatchGroup> findByTenantIdAndCorrelationKey(String tenantId, String correlationKey);
}
