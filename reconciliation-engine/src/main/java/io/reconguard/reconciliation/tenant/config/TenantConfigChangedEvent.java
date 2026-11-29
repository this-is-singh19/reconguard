package io.reconguard.reconciliation.tenant.config;

/** G2.3: published (Spring application event) after a tenant's config was saved. Local instance cache is already evicted. */
public record TenantConfigChangedEvent(String tenantId, TenantConfig newConfig) {
}
