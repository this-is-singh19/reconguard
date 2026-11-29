package io.reconguard.reconciliation.management.api;

import io.reconguard.reconciliation.deadletter.DeadLetterAdminService;
import io.reconguard.reconciliation.domain.DeadLetterEvent;
import io.reconguard.reconciliation.management.security.AuthenticatedTenant;
import io.reconguard.reconciliation.management.security.Roles;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;

/** G3.4: list, inspect, re-drive or discard the caller's dead-lettered events (tenant from the JWT only). */
@RestController
@RequestMapping("/api/v1/admin/dead-letters")
@Tag(name = "Dead letters")
@SecurityRequirement(name = "bearerAuth")
public class DeadLetterController {

    /** Summary row: no payload (it can contain business data); fetch one id to see it. */
    public record DeadLetterSummary(Long id, String transactionId, String orderId, String originalTopic,
                                    String failureReason, String status, Instant receivedAt) {
    }

    public record DeadLetterDetail(Long id, String transactionId, String orderId, String originalTopic,
                                   String failureReason, String stackSummary, String payload, String status,
                                   Instant receivedAt, Instant resolvedAt, String resolvedBy) {
    }

    public record DeadLetterPage(List<DeadLetterSummary> items, long total, int page, int size) {
    }

    private final DeadLetterAdminService service;
    private final AuthenticatedTenant tenant;

    public DeadLetterController(DeadLetterAdminService service, AuthenticatedTenant tenant) {
        this.service = service;
        this.tenant = tenant;
    }

    @GetMapping
    @PreAuthorize(Roles.CAN_READ)
    @Operation(summary = "List dead letters of the tenant (status DEAD by default; also REDRIVEN, DISCARDED)")
    public DeadLetterPage list(@RequestParam(required = false) String status,
                               @RequestParam(defaultValue = "0") int page,
                               @RequestParam(defaultValue = "50") int size) {
        var result = service.list(tenant.currentTenantId(), status, page, size);
        return new DeadLetterPage(result.getContent().stream().map(DeadLetterController::summary).toList(),
                result.getTotalElements(), result.getNumber(), result.getSize());
    }

    @GetMapping("/{id}")
    @PreAuthorize(Roles.CAN_READ)
    @Operation(summary = "Inspect one dead letter: reason, stack summary and stored payload")
    public DeadLetterDetail get(@PathVariable long id) {
        return detail(service.get(tenant.currentTenantId(), id));
    }

    @PostMapping("/{id}/redrive")
    @PreAuthorize(Roles.CAN_WRITE)
    @Operation(summary = "Re-publish the stored event to the raw topic (fresh message id); 409 if not DEAD or no payload")
    public DeadLetterDetail redrive(@PathVariable long id) {
        return detail(service.redrive(tenant.currentTenantId(), id, actor()));
    }

    @PostMapping("/{id}/discard")
    @PreAuthorize(Roles.CAN_WRITE)
    @Operation(summary = "Mark a dead letter as discarded (kept for audit, no longer counted in DLQ depth)")
    public DeadLetterDetail discard(@PathVariable long id) {
        return detail(service.discard(tenant.currentTenantId(), id, actor()));
    }

    private static String actor() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null ? auth.getName() : "unknown";
    }

    private static DeadLetterSummary summary(DeadLetterEvent e) {
        return new DeadLetterSummary(e.getId(), e.getTransactionId(), e.getOrderId(), e.getOriginalTopic(),
                e.getFailureReason(), e.getStatus(), e.getReceivedAt());
    }

    private static DeadLetterDetail detail(DeadLetterEvent e) {
        return new DeadLetterDetail(e.getId(), e.getTransactionId(), e.getOrderId(), e.getOriginalTopic(),
                e.getFailureReason(), e.getStackSummary(), e.getPayload(), e.getStatus(), e.getReceivedAt(),
                e.getResolvedAt(), e.getResolvedBy());
    }
}
