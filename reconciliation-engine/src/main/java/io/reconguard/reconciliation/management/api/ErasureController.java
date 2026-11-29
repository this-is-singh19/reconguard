package io.reconguard.reconciliation.management.api;

import io.reconguard.reconciliation.lifecycle.ErasureService;
import io.reconguard.reconciliation.management.security.AuthenticatedTenant;
import io.reconguard.reconciliation.management.security.Roles;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** G2.6: GDPR erasure for the caller's tenant (tenant from the JWT only). See ADR 0033 for what is and is not erased. */
@RestController
@RequestMapping("/api/v1/admin/erasure")
@Tag(name = "Erasure")
@SecurityRequirement(name = "bearerAuth")
public class ErasureController {

    /** The order id or correlation key that identifies the data subject's records. */
    public record ErasureRequest(String subjectReference) {
    }

    private final ErasureService service;
    private final AuthenticatedTenant tenant;

    public ErasureController(ErasureService service, AuthenticatedTenant tenant) {
        this.service = service;
        this.tenant = tenant;
    }

    @PostMapping
    @PreAuthorize(Roles.CAN_WRITE)
    @Operation(summary = "Pseudonymise and clear PII-bearing fields of one subject reference; returns rows touched per table")
    public Map<String, Integer> erase(@RequestBody ErasureRequest request) {
        return service.erase(tenant.currentTenantId(), request.subjectReference());
    }
}
