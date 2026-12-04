package io.reconguard.reconciliation.management.api;

import io.reconguard.reconciliation.management.security.AuthenticatedTenant;
import io.reconguard.reconciliation.management.security.Roles;
import io.reconguard.reconciliation.management.service.ManagementExceptions.NotFoundException;
import io.reconguard.reconciliation.tenant.config.TenantConfig;
import io.reconguard.reconciliation.tenant.config.TenantConfigService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** G2.3: the authenticated tenant's matching rules. The tenant comes from the JWT only (D1). */
@RestController
@RequestMapping("/api/v1/tenant-config")
@Tag(name = "Tenant config")
@SecurityRequirement(name = "bearerAuth")
public class TenantConfigController {

    private final TenantConfigService service;
    private final AuthenticatedTenant authenticatedTenant;

    public TenantConfigController(TenantConfigService service, AuthenticatedTenant authenticatedTenant) {
        this.service = service;
        this.authenticatedTenant = authenticatedTenant;
    }

    @GetMapping
    @PreAuthorize(Roles.CAN_READ)
    @Operation(summary = "Stored overrides (unset fields use the global defaults)")
    public TenantConfig get() {
        return service.getStored(authenticatedTenant.currentTenantId()).masked();
    }

    @GetMapping("/effective")
    @PreAuthorize(Roles.CAN_READ)
    @Operation(summary = "Effective rules after applying global defaults")
    public TenantConfig effective() {
        return service.get(authenticatedTenant.currentTenantId()).masked();
    }

    @PutMapping
    @PreAuthorize(Roles.CAN_WRITE)
    @Operation(summary = "Replace the tenant's overrides; invalid values answer 400")
    public TenantConfig put(@RequestBody TenantConfig config) {
        String tenant = authenticatedTenant.currentTenantId();
        TenantConfig toStore = config.keepingStoredSecrets(service.getStored(tenant));
        if (!service.update(tenant, toStore)) {
            throw new NotFoundException("Unknown tenant " + tenant);
        }
        return toStore.masked();
    }
}
