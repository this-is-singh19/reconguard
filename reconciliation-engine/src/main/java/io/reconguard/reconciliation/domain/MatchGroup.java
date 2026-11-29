package io.reconguard.reconciliation.domain;

import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** G1.6: 1:N / N:1 match group hanging off an anchor leg. */
@Entity
@Table(name = "match_groups")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class MatchGroup {

    public static final String OPEN = "OPEN";
    public static final String CLOSED = "CLOSED";

    @Id
    @Column(name = "group_id")
    private UUID id;

    @Column(name = "tenant_id", nullable = false, length = 64)
    private String tenantId;

    @Column(name = "correlation_key", nullable = false, length = 128)
    private String correlationKey;

    @Column(name = "anchor_transaction_id", nullable = false, length = 64)
    private String anchorTransactionId;

    @Column(name = "currency", nullable = false, length = 3)
    private String currency;

    @Column(name = "anchor_amount", nullable = false, precision = 18, scale = 4)
    private BigDecimal anchorAmount;

    @Column(name = "attached_amount", nullable = false, precision = 18, scale = 4)
    private BigDecimal attachedAmount;

    @Column(name = "residual_amount", nullable = false, precision = 18, scale = 4)
    private BigDecimal residualAmount;

    @Column(name = "status", nullable = false, length = 16)
    private String status;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at")
    private Instant updatedAt;

    public boolean isClosed() {
        return CLOSED.equals(status);
    }
}
