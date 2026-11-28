package io.reconguard.reconciliation.management.api;

import io.reconguard.reconciliation.management.dto.Dtos.KnownIssueRequest;
import io.reconguard.reconciliation.management.dto.Dtos.KnownIssueView;
import io.reconguard.reconciliation.management.security.Roles;
import io.reconguard.reconciliation.management.service.KnownIssueService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.List;

/** D2: the known-issue catalogue (global, not per tenant). Writes are RECON_ADMIN only (D4). */
@RestController
@RequestMapping("/api/v1/known-issues")
@Tag(name = "Known issues")
@SecurityRequirement(name = "bearerAuth")
public class KnownIssueController {

    private final KnownIssueService service;

    public KnownIssueController(KnownIssueService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize(Roles.CAN_READ)
    @Operation(summary = "List known issues")
    public List<KnownIssueView> list() {
        return service.list();
    }

    @GetMapping("/{id}")
    @PreAuthorize(Roles.CAN_READ)
    @Operation(summary = "Get a known issue")
    public KnownIssueView get(@PathVariable String id) {
        return service.get(id);
    }

    @PostMapping
    @PreAuthorize(Roles.CAN_WRITE)
    @Operation(summary = "Create a known issue; its embedding is computed and stored")
    public ResponseEntity<KnownIssueView> create(@Valid @RequestBody KnownIssueRequest request) {
        KnownIssueView created = service.create(request);
        return ResponseEntity.created(URI.create("/api/v1/known-issues/" + created.issueId())).body(created);
    }

    @DeleteMapping("/{id}")
    @PreAuthorize(Roles.CAN_WRITE)
    @Operation(summary = "Delete a known issue")
    @org.springframework.web.bind.annotation.ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable String id) {
        service.delete(id);
    }
}
