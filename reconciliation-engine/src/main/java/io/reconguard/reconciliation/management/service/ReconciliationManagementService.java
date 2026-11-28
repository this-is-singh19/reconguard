package io.reconguard.reconciliation.management.service;

import io.reconguard.reconciliation.domain.TransactionRecord;
import io.reconguard.reconciliation.management.dto.Dtos.PageResponse;
import io.reconguard.reconciliation.management.dto.Dtos.ReconciliationView;
import io.reconguard.reconciliation.management.dto.Dtos.SummaryResponse;
import io.reconguard.reconciliation.management.service.ManagementExceptions.ConflictException;
import io.reconguard.reconciliation.management.service.ManagementExceptions.NotFoundException;
import io.reconguard.reconciliation.repository.ReconciliationFailureRepository;
import io.reconguard.reconciliation.repository.TransactionRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** D2: tenant-scoped reads and the manual resolve action. The tenant always comes from the caller's JWT. */
@Service
public class ReconciliationManagementService {

    public static final Set<String> STATUSES = Set.of("MATCHED", "UNRESOLVED", "FAILED", "RESOLVED");
    static final int MAX_PAGE_SIZE = 100;

    private final TransactionRepository transactions;
    private final ReconciliationFailureRepository failures;

    public ReconciliationManagementService(TransactionRepository transactions, ReconciliationFailureRepository failures) {
        this.transactions = transactions;
        this.failures = failures;
    }

    @Transactional(readOnly = true)
    public PageResponse<ReconciliationView> search(String tenantId, String status, Instant from, Instant to,
                                                   int page, int size) {
        if (status != null && !STATUSES.contains(status)) {
            throw new IllegalArgumentException("status must be one of " + STATUSES);
        }
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException("page must be >= 0 and size between 1 and " + MAX_PAGE_SIZE);
        }
        if (from != null && to != null && from.isAfter(to)) {
            throw new IllegalArgumentException("from must not be after to");
        }
        Specification<TransactionRecord> spec = (root, q, cb) -> cb.equal(root.get("tenantId"), tenantId);
        if (status != null) {
            spec = spec.and((root, q, cb) -> cb.equal(root.get("status"), status));
        }
        if (from != null) {
            spec = spec.and((root, q, cb) -> cb.greaterThanOrEqualTo(root.<Instant>get("eventTimestamp"), from));
        }
        if (to != null) {
            spec = spec.and((root, q, cb) -> cb.lessThanOrEqualTo(root.<Instant>get("eventTimestamp"), to));
        }
        Page<TransactionRecord> result = transactions.findAll(spec,
                PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "eventTimestamp").and(Sort.by("id"))));
        return new PageResponse<>(result.map(ReconciliationView::of).getContent(), result.getNumber(),
                result.getSize(), result.getTotalElements(), result.getTotalPages());
    }

    @Transactional(readOnly = true)
    public ReconciliationView get(String tenantId, String id) {
        return ReconciliationView.of(find(tenantId, id));
    }

    /** Operator resolves a FAILED reconciliation: transaction becomes RESOLVED and its failure row resolved. */
    @Transactional
    public ReconciliationView resolve(String tenantId, String id) {
        TransactionRecord tx = find(tenantId, id);
        if (!"FAILED".equals(tx.getStatus())) {
            throw new ConflictException("Only FAILED reconciliations can be resolved; current status is " + tx.getStatus());
        }
        tx.setStatus("RESOLVED");
        transactions.save(tx);
        failures.findByTenantIdAndTransactionId(tenantId, id).ifPresent(f -> {
            f.setResolved(true);
            failures.save(f);
        });
        return ReconciliationView.of(tx);
    }

    @Transactional(readOnly = true)
    public SummaryResponse summary(String tenantId) {
        Map<String, Long> byStatus = new LinkedHashMap<>();
        STATUSES.stream().sorted().forEach(s -> byStatus.put(s, 0L));
        long total = 0;
        for (Object[] row : transactions.countByStatusForTenant(tenantId)) {
            long n = ((Number) row[1]).longValue();
            byStatus.merge(String.valueOf(row[0]), n, Long::sum);
            total += n;
        }
        return new SummaryResponse(tenantId, total, byStatus);
    }

    private TransactionRecord find(String tenantId, String id) {
        return transactions.findByIdAndTenantId(id, tenantId)
                .orElseThrow(() -> new NotFoundException("Reconciliation " + id + " not found"));
    }
}
