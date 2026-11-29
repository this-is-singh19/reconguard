package io.reconguard.reconciliation.management.api;

import io.reconguard.reconciliation.management.security.AuthenticatedTenant;
import io.reconguard.reconciliation.management.security.Roles;
import io.reconguard.reconciliation.management.service.ThreeWayMatchService;
import io.reconguard.reconciliation.management.service.ThreeWayMatchService.ThreeWayView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** G2.4: order / payment / settlement state per correlation key (the order id unless the gateway sent a key). */
@RestController
@RequestMapping("/api/v1/reconciliations/by-key")
@Tag(name = "Three-way match")
@SecurityRequirement(name = "bearerAuth")
public class ThreeWayController {

    private final ThreeWayMatchService service;
    private final AuthenticatedTenant tenant;

    public ThreeWayController(ThreeWayMatchService service, AuthenticatedTenant tenant) {
        this.service = service;
        this.tenant = tenant;
    }

    @GetMapping("/{correlationKey}/three-way")
    @PreAuthorize(Roles.CAN_READ)
    @Operation(summary = "State of each leg (order, payment, settlement) of one correlation key")
    public ThreeWayView threeWay(@PathVariable String correlationKey) {
        return service.get(tenant.currentTenantId(), correlationKey);
    }
}
