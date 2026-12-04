package io.reconguard.reconciliation.management.api;

import io.reconguard.reconciliation.management.security.Roles;
import io.reconguard.reconciliation.tenant.config.TenantConfig;
import io.reconguard.reconciliation.tenant.onboarding.TenantOnboardingService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** G5.9: tenant onboarding. RECON_ADMIN only. The new tenant id comes from the body (it is not the caller's tenant). */
@RestController
@RequestMapping("/api/v1/admin/tenants")
@Tag(name = "Tenant onboarding")
@SecurityRequirement(name = "bearerAuth")
public class TenantAdminController {

    public record OnboardRequest(String tenantId, String name, TenantConfig config) {
    }

    private final TenantOnboardingService service;

    public TenantAdminController(TenantOnboardingService service) {
        this.service = service;
    }

    @PostMapping
    @PreAuthorize(Roles.CAN_WRITE)
    @Operation(summary = "Create a tenant (201 + one-time webhook secret) or return the existing one (200, idempotent)")
    public ResponseEntity<TenantOnboardingService.Result> onboard(@RequestBody OnboardRequest body) {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        String actor = auth != null ? auth.getName() : "unknown";
        var result = service.onboard(body.tenantId(), body.name(), body.config(), actor);
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK).body(result);
    }
}
