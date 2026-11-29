package io.reconguard.reconciliation.management.api;

import io.reconguard.reconciliation.management.security.AuthenticatedTenant;
import io.reconguard.reconciliation.management.security.Roles;
import io.reconguard.reconciliation.replay.ReplayService;
import io.reconguard.reconciliation.replay.ReplayService.ReplayResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;

/** G2.5: admin replay of the caller's tenant (tenant from the JWT only). See docs/RUNBOOK.md, "Reprocessing". */
@RestController
@RequestMapping("/api/v1/admin/replays")
@Tag(name = "Replay")
@SecurityRequirement(name = "bearerAuth")
public class ReplayController {

    /** from inclusive, to exclusive, on the leg event time. replayId optional: reuse it to resume a partial replay. */
    public record ReplayRequest(Instant from, Instant to, Boolean includeMatched, String replayId) {
    }

    private final ReplayService service;
    private final AuthenticatedTenant tenant;

    public ReplayController(ReplayService service, AuthenticatedTenant tenant) {
        this.service = service;
        this.tenant = tenant;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PreAuthorize(Roles.CAN_WRITE)
    @Operation(summary = "Re-publish a time range of the tenant's unresolved and failed legs for matching again (idempotent)")
    public ReplayResult replay(@RequestBody ReplayRequest request) {
        return service.replay(tenant.currentTenantId(), request.from(), request.to(),
                Boolean.TRUE.equals(request.includeMatched()), request.replayId());
    }
}
