package io.reconguard.reconciliation.management.dto;

import io.reconguard.reconciliation.domain.TransactionRecord;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Request/response shapes of the management API (D2). */
public final class Dtos {

    private Dtos() {
    }

    public record PageResponse<T>(List<T> content, int page, int size, long totalElements, int totalPages) {
    }

    public record ReconciliationView(String id, String tenantId, String orderId, String type, String status,
                                     BigDecimal amount, String currency, Instant eventTimestamp,
                                     String matchedWithTransactionId, Instant createdAt) {
        public static ReconciliationView of(TransactionRecord t) {
            return new ReconciliationView(t.getId(), t.getTenantId(), t.getOrderId(), t.getType(), t.getStatus(),
                    t.getAmount(), t.getCurrency(), t.getEventTimestamp(), t.getMatchedWithTransactionId(),
                    t.getCreatedAt());
        }
    }

    public record SummaryResponse(String tenantId, long total, Map<String, Long> byStatus) {
    }

    public record KnownIssueRequest(@Size(max = 64) String issueId,
                                    @NotBlank @Size(max = 128) String patternName,
                                    @NotBlank @Size(max = 64) String category,
                                    @NotBlank String description,
                                    @NotBlank String recommendedAction) {
    }

    public record KnownIssueView(String issueId, String patternName, String category, String description,
                                 String recommendedAction, boolean embedded, Instant createdAt) {
    }
}
