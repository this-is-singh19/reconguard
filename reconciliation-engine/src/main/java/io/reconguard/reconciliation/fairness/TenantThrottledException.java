package io.reconguard.reconciliation.fairness;

/** G3.6: the tenant is at its concurrency cap. Retryable: the record goes to a retry topic and comes back later. */
public class TenantThrottledException extends RuntimeException {

    public TenantThrottledException(String tenantId) {
        super("Tenant " + tenantId + " is at its in-flight cap; retrying later");
    }
}
