package io.reconguard.reconciliation.management.api;

import io.reconguard.reconciliation.discovery.FailureDiscoveryService;
import io.reconguard.reconciliation.discovery.FailureDiscoveryService.ApproveRequest;
import io.reconguard.reconciliation.discovery.FailureDiscoveryService.Proposal;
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
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** G4.6: review of proposed known issues discovered from recurring NEEDS_REVIEW failures (tenant from the JWT only). */
@RestController
@RequestMapping("/api/v1/failure-patterns")
@Tag(name = "Failure patterns")
@SecurityRequirement(name = "bearerAuth")
public class FailurePatternController {

    private final FailureDiscoveryService service;
    private final AuthenticatedTenant tenant;

    public FailurePatternController(FailureDiscoveryService service, AuthenticatedTenant tenant) {
        this.service = service;
        this.tenant = tenant;
    }

    @GetMapping
    @PreAuthorize(Roles.CAN_READ)
    @Operation(summary = "List proposed known issues for the tenant (optional status filter)")
    public List<Proposal> list(@RequestParam(required = false) String status) {
        return service.list(tenant.currentTenantId(), status);
    }

    @PostMapping("/{id}/approve")
    @PreAuthorize(Roles.CAN_WRITE)
    @Operation(summary = "Approve: creates a tenant-scoped known issue (embedded) from the proposal; audited")
    public Proposal approve(@PathVariable long id, @RequestBody ApproveRequest body) {
        return service.approve(tenant.currentTenantId(), id, actor(), body);
    }

    @PostMapping("/{id}/reject")
    @PreAuthorize(Roles.CAN_WRITE)
    @Operation(summary = "Reject a pending proposal; audited")
    public Proposal reject(@PathVariable long id) {
        return service.reject(tenant.currentTenantId(), id, actor());
    }

    private static String actor() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null ? auth.getName() : "unknown";
    }
}
