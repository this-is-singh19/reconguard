package io.reconguard.reconciliation.management.api;

import io.reconguard.reconciliation.anomaly.AnomalyDetectionService;
import io.reconguard.reconciliation.anomaly.AnomalyDetectionService.AnomalyRow;
import io.reconguard.reconciliation.management.security.AuthenticatedTenant;
import io.reconguard.reconciliation.management.security.Roles;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** G4.5: read-only list of the caller's detected anomalies, newest first (tenant from the JWT only). */
@RestController
@RequestMapping("/api/v1/anomalies")
@Tag(name = "Anomalies")
@SecurityRequirement(name = "bearerAuth")
public class AnomalyController {

    private static final int MAX_SIZE = 200;

    public record AnomalyPage(List<AnomalyRow> items, long total, int page, int size) {
    }

    private final AnomalyDetectionService service;
    private final AuthenticatedTenant tenant;

    public AnomalyController(AnomalyDetectionService service, AuthenticatedTenant tenant) {
        this.service = service;
        this.tenant = tenant;
    }

    @GetMapping
    @PreAuthorize(Roles.CAN_READ)
    @Operation(summary = "List anomalies detected for the tenant, newest first")
    public AnomalyPage list(@RequestParam(defaultValue = "0") int page,
                            @RequestParam(defaultValue = "50") int size) {
        int p = Math.max(page, 0);
        int s = Math.min(Math.max(size, 1), MAX_SIZE);
        String t = tenant.currentTenantId();
        return new AnomalyPage(service.list(t, p, s), service.count(t), p, s);
    }
}
