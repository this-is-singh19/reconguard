package io.reconguard.reconciliation.domain;

import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.Instant;

/** G1.3: a leg waiting for its counterpart. Row exists exactly while the transaction is UNRESOLVED. */
@Entity
@Table(name = "pending_legs")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PendingLeg {

    @Id
    @Column(name = "transaction_id", length = 64)
    private String transactionId;

    @Column(name = "tenant_id", nullable = false, length = 64)
    private String tenantId;

    @Column(name = "correlation_key", nullable = false, length = 128)
    private String correlationKey;

    @Column(name = "leg_type", nullable = false, length = 32)
    private String legType;

    @Column(name = "amount", nullable = false, precision = 18, scale = 4)
    private BigDecimal amount;

    @Column(name = "currency", nullable = false, length = 3)
    private String currency;

    @Column(name = "event_timestamp", nullable = false)
    private Instant eventTimestamp;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "created_at", insertable = false, updatable = false)
    private Instant createdAt;
}
