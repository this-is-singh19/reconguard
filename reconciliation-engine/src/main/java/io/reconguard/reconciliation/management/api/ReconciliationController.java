package io.reconguard.reconciliation.management.api;

import io.reconguard.reconciliation.management.dto.Dtos.PageResponse;
import io.reconguard.reconciliation.management.dto.Dtos.ReconciliationView;
import io.reconguard.reconciliation.management.dto.Dtos.SummaryResponse;
import io.reconguard.reconciliation.management.security.AuthenticatedTenant;
import io.reconguard.reconciliation.management.security.Roles;
import io.reconguard.reconciliation.management.service.ReconciliationManagementService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import io.reconguard.reconciliation.reporting.ReconciliationExportService;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.time.Instant;

/** D2: tenant-scoped reconciliation views. The tenant is the JWT {@code tenantId} claim, never a parameter. */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "Reconciliations")
@SecurityRequirement(name = "bearerAuth")
public class ReconciliationController {

    private final ReconciliationManagementService service;
    private final AuthenticatedTenant tenant;

    private final ReconciliationExportService exporter;

    public ReconciliationController(ReconciliationManagementService service, AuthenticatedTenant tenant,
                                    ReconciliationExportService exporter) {
        this.service = service;
        this.tenant = tenant;
        this.exporter = exporter;
    }

    @GetMapping("/reconciliations/export")
    @PreAuthorize(Roles.CAN_READ)
    @Operation(summary = "Stream the caller's reconciliations as CSV or JSON (format=csv|json)")
    public ResponseEntity<StreamingResponseBody> export(
            @RequestParam(defaultValue = "csv") String format,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to) {
        ReconciliationExportService.validate(status, format, from, to);
        String tenantId = tenant.currentTenantId();
        StreamingResponseBody body = out -> exporter.export(tenantId, status, from, to, format, out);
        return ResponseEntity.ok()
                .contentType("csv".equals(format) ? MediaType.parseMediaType("text/csv") : MediaType.APPLICATION_JSON)
                .header("Content-Disposition", "attachment; filename=\"reconciliations." + format + "\"")
                .body(body);
    }

    @GetMapping("/reconciliations")
    @PreAuthorize(Roles.CAN_READ)
    @Operation(summary = "List reconciliations (paginated; filter by status and event-time range)")
    public PageResponse<ReconciliationView> list(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return service.search(tenant.currentTenantId(), status, from, to, page, size);
    }

    @GetMapping("/reconciliations/{id}")
    @PreAuthorize(Roles.CAN_READ)
    @Operation(summary = "Get one reconciliation")
    public ReconciliationView get(@PathVariable String id) {
        return service.get(tenant.currentTenantId(), id);
    }

    @PostMapping("/reconciliations/{id}/resolve")
    @PreAuthorize(Roles.CAN_WRITE)
    @Operation(summary = "Manually resolve a FAILED reconciliation")
    public ReconciliationView resolve(@PathVariable String id) {
        return service.resolve(tenant.currentTenantId(), id);
    }

    @GetMapping("/metrics/summary")
    @PreAuthorize(Roles.CAN_READ)
    @Operation(summary = "Reconciliation counts by status for the caller's tenant")
    public SummaryResponse summary() {
        return service.summary(tenant.currentTenantId());
    }
}
