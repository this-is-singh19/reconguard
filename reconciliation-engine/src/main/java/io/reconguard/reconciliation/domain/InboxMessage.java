package io.reconguard.reconciliation.domain;

import jakarta.persistence.*;
import lombok.*;

import java.io.Serializable;
import java.time.Instant;

/** G1.4: processed-message marker, unique per (tenant, message id). */
@Entity
@Table(name = "inbox_messages")
@IdClass(InboxMessage.Key.class)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class InboxMessage {

    @Id
    @Column(name = "tenant_id", length = 64)
    private String tenantId;

    @Id
    @Column(name = "message_id", length = 255)
    private String messageId;

    @Column(name = "processed_at", nullable = false)
    private Instant processedAt;

    public record Key(String tenantId, String messageId) implements Serializable {
    }
}
