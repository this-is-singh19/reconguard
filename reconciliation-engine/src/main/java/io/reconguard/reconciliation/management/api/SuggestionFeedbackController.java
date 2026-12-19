package io.reconguard.reconciliation.management.api;

import io.reconguard.reconciliation.management.security.AuthenticatedTenant;
import io.reconguard.reconciliation.management.security.Roles;
import io.reconguard.reconciliation.management.service.AutoResolveUndoService;
import io.reconguard.reconciliation.management.service.SuggestionFeedbackService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** G4.3: operators judge AI suggestions; quality stats and proposed cut-offs are derived from those verdicts. */
@RestController
@RequestMapping("/api/v1/suggestions")
@Tag(name = "Suggestion feedback")
@SecurityRequirement(name = "bearerAuth")
public class SuggestionFeedbackController {

    public record FeedbackRequest(String verdict, String correctedIssueId, String comment) {
    }

    public record UndoRequest(String reason) {
    }

    private final SuggestionFeedbackService service;
    private final AuthenticatedTenant tenant;
    private final AutoResolveUndoService undoService;

    public SuggestionFeedbackController(SuggestionFeedbackService service, AuthenticatedTenant tenant,
                                        AutoResolveUndoService undoService) {
        this.service = service;
        this.undoService = undoService;
        this.tenant = tenant;
    }

    @PostMapping("/{suggestionId}/feedback")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize(Roles.CAN_WRITE)
    @Operation(summary = "Record ACCEPTED / REJECTED / CORRECTED (+correctedIssueId) for a suggestion; resubmitting replaces it")
    public void submit(@PathVariable String suggestionId, @RequestBody FeedbackRequest body) {
        service.submit(tenant.currentTenantId(), suggestionId, body.verdict(), body.correctedIssueId(),
                body.comment(), actor());
    }

    @PostMapping("/{suggestionId}/undo-auto-resolve")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize(Roles.CAN_WRITE)
    @Operation(summary = "G4.4: undo an auto-applied suggestion (reopens the failure, audited); 409 if not auto-applied")
    public void undoAutoResolve(@PathVariable String suggestionId, @RequestBody(required = false) UndoRequest body) {
        undoService.undo(tenant.currentTenantId(), suggestionId, actor(), body == null ? null : body.reason());
    }

    @GetMapping
    @PreAuthorize(Roles.CAN_READ)
    @Operation(summary = "G5.10b: list the tenant's AI resolution suggestions (newest first, optional status filter)")
    public List<SuggestionFeedbackService.SuggestionRow> list(
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "50") int size) {
        return service.list(tenant.currentTenantId(), status, size);
    }

    @GetMapping("/feedback/stats")
    @PreAuthorize(Roles.CAN_READ)
    @Operation(summary = "Acceptance rate per tier and precision of AUTO_RESOLVED, from operator feedback")
    public SuggestionFeedbackService.Stats stats() {
        return service.stats(tenant.currentTenantId());
    }

    @GetMapping("/feedback/threshold-proposals")
    @PreAuthorize(Roles.CAN_READ)
    @Operation(summary = "Cut-offs proposed by the calibration job (never applied automatically)")
    public List<SuggestionFeedbackService.Proposal> proposals() {
        return service.proposals(tenant.currentTenantId());
    }

    private static String actor() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null ? auth.getName() : "unknown";
    }
}
