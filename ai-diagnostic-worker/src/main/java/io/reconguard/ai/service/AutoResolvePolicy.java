package io.reconguard.ai.service;

/** G2.3: whether a tenant has opted in to AUTO_RESOLVED suggestions. When not, a high-confidence match is only AUTO_CLASSIFIED. */
public interface AutoResolvePolicy {
    boolean isAutoResolveAllowed(String tenantId);

    /** G4.4: dry-run (default on in production wiring) records what would be auto-applied without applying it. */
    default boolean isDryRun(String tenantId) {
        return false;
    }
}
