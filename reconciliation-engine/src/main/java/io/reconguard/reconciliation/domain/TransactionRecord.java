package io.reconguard.reconciliation.domain;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "transactions")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class TransactionRecord {

    @Id
    @Column(name = "transaction_id", length = 64)
    private String id;

    @Column(name = "tenant_id", nullable = false)
    private String tenantId;

    @Column(name = "order_id", nullable = false)
    private String orderId;

    @Column(name = "amount", nullable = false, precision = 18, scale = 4)
    private BigDecimal amount;

    @Column(name = "currency", nullable = false)
    private String currency;

    @Column(name = "type", nullable = false)
    private String type;

    @Column(name = "status", nullable = false)
    private String status;

    @Column(name = "event_timestamp", nullable = false)
    private Instant eventTimestamp;

    /** Id of the counterpart leg this leg was matched with (null while UNRESOLVED). */
    @Column(name = "matched_with_transaction_id")
    private String matchedWithTransactionId;

    /** G1.1: key tying the legs of one business transaction together; null on legacy rows (use orderId). */
    @Column(name = "correlation_key", length = 128)
    private String correlationKey;

    /** G1.2: gateway the leg came from; selects the SLA in gateway_profiles. */
    @Column(name = "gateway", length = 64)
    private String gateway;

    /** G1.2: when an UNRESOLVED leg is failed by the sweeper. */
    @Column(name = "expires_at")
    private Instant expiresAt;

    /** G1.6: match group this leg belongs to (as anchor or attached leg). */
    @Column(name = "match_group_id")
    private java.util.UUID matchGroupId;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private Instant updatedAt;

    /** Optimistic lock (A3.11). Null on a new, unsaved entity. */
    @Version
    @Column(name = "version", nullable = false)
    private Long version;
}
