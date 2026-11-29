package io.reconguard.ai.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "known_issues")
public class KnownIssue {

    @Id
    @Column(name = "issue_id", length = 64)
    private String issueId;

    @Column(name = "pattern_name", nullable = false, length = 128)
    private String patternName;

    @Column(name = "category", nullable = false, length = 64)
    private String category;

    @Column(name = "description", nullable = false, columnDefinition = "TEXT")
    private String description;

    @Column(name = "recommended_action", nullable = false, columnDefinition = "TEXT")
    private String recommendedAction;

    /** G1.9: null = global issue visible to every tenant; set = visible to that tenant only. */
    @Column(name = "tenant_id", length = 64)
    private String tenantId;

    /** G1.9: optional per-issue override of the AUTO_CLASSIFIED cutoff (0.75). Null = use the default. */
    @Column(name = "confidence_threshold", precision = 5, scale = 4)
    private java.math.BigDecimal confidenceThreshold;

    /** G4.1: optional pin; when set the issue is only a candidate for failures of this gateway. */
    @Column(name = "gateway", length = 64)
    private String gateway;

    /** G4.1: optional pin to a gateway error code. */
    @Column(name = "error_code", length = 64)
    private String errorCode;

    @Column(name = "context_version", nullable = false)
    private int contextVersion = 1;

    @Column(name = "created_at")
    private Instant createdAt;

    @Column(name = "updated_at")
    private Instant updatedAt;
}