package io.reconguard.reconciliation.repository;

import io.reconguard.reconciliation.domain.DeadLetterEvent;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;
import org.springframework.stereotype.Repository;

@Repository
public interface DeadLetterEventRepository extends JpaRepository<DeadLetterEvent, Long> {

    Page<DeadLetterEvent> findByTenantIdAndStatusOrderByReceivedAtDesc(String tenantId, String status, Pageable pageable);

    Optional<DeadLetterEvent> findByIdAndTenantId(Long id, String tenantId);

    long countByStatus(String status);
}
