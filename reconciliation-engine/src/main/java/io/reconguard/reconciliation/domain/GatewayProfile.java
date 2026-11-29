package io.reconguard.reconciliation.domain;

import jakarta.persistence.*;
import lombok.*;

import java.io.Serializable;

/** G1.2: per-tenant, per-gateway SLA (how long a leg may wait for its counterpart). */
@Entity
@Table(name = "gateway_profiles")
@IdClass(GatewayProfile.Key.class)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class GatewayProfile {

    @Id
    @Column(name = "tenant_id", length = 64)
    private String tenantId;

    @Id
    @Column(name = "gateway", length = 64)
    private String gateway;

    @Column(name = "sla_seconds", nullable = false)
    private int slaSeconds;

    public record Key(String tenantId, String gateway) implements Serializable {
    }
}
