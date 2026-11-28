package io.reconguard.reconciliation.management;

import io.reconguard.reconciliation.domain.ReconciliationFailure;
import io.reconguard.reconciliation.domain.TransactionRecord;
import io.reconguard.reconciliation.management.service.ManagementExceptions.ConflictException;
import io.reconguard.reconciliation.management.service.ManagementExceptions.NotFoundException;
import io.reconguard.reconciliation.management.service.ReconciliationManagementService;
import io.reconguard.reconciliation.repository.ReconciliationFailureRepository;
import io.reconguard.reconciliation.repository.TransactionRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ReconciliationManagementServiceTest {

    private final TransactionRepository txRepo = mock(TransactionRepository.class);
    private final ReconciliationFailureRepository failRepo = mock(ReconciliationFailureRepository.class);
    private final ReconciliationManagementService service = new ReconciliationManagementService(txRepo, failRepo);

    private static TransactionRecord tx(String status) {
        return TransactionRecord.builder().id("tx1").tenantId("t1").orderId("o1").amount(new BigDecimal("5"))
                .currency("USD").type("ORDER").status(status).eventTimestamp(Instant.now()).build();
    }

    @Test
    @DisplayName("resolve moves a FAILED transaction to RESOLVED and marks its failure row resolved")
    void resolveFailed() {
        when(txRepo.findByIdAndTenantId("tx1", "t1")).thenReturn(Optional.of(tx("FAILED")));
        ReconciliationFailure f = ReconciliationFailure.builder().id(java.util.UUID.randomUUID()).tenantId("t1").build();
        when(failRepo.findByTenantIdAndTransactionId("t1", "tx1")).thenReturn(Optional.of(f));

        assertThat(service.resolve("t1", "tx1").status()).isEqualTo("RESOLVED");
        assertThat(f.isResolved()).isTrue();
        verify(failRepo).save(f);
    }

    @Test
    @DisplayName("resolve of a non-FAILED transaction is a conflict")
    void resolveMatchedConflicts() {
        when(txRepo.findByIdAndTenantId("tx1", "t1")).thenReturn(Optional.of(tx("MATCHED")));
        assertThatThrownBy(() -> service.resolve("t1", "tx1")).isInstanceOf(ConflictException.class);
        verify(txRepo, never()).save(any());
    }

    @Test
    @DisplayName("another tenant's id is not found (tenant isolation)")
    void otherTenantNotFound() {
        when(txRepo.findByIdAndTenantId("tx1", "t2")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.get("t2", "tx1")).isInstanceOf(NotFoundException.class);
    }

    @Test
    @DisplayName("search validates status, paging and date range")
    void searchValidation() {
        assertThatThrownBy(() -> service.search("t1", "BOGUS", null, null, 0, 20)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.search("t1", null, null, null, 0, 1000)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.search("t1", null, Instant.now(), Instant.now().minusSeconds(5), 0, 20))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("summary fills every status with zero and totals the counts")
    void summary() {
        when(txRepo.countByStatusForTenant("t1")).thenReturn(List.<Object[]>of(new Object[]{"MATCHED", 3L}, new Object[]{"FAILED", 2L}));
        var s = service.summary("t1");
        assertThat(s.total()).isEqualTo(5);
        assertThat(s.byStatus()).containsEntry("MATCHED", 3L).containsEntry("FAILED", 2L)
                .containsEntry("UNRESOLVED", 0L).containsEntry("RESOLVED", 0L);
    }
}
