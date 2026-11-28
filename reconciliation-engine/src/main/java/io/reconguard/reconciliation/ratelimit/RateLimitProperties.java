package io.reconguard.reconciliation.ratelimit;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** reconguard.ratelimit.*: per-tier requests/minute and tenant-to-tier assignment (default FREE). */
@ConfigurationProperties(prefix = "reconguard.ratelimit")
public class RateLimitProperties {

    public enum Tier { FREE, PRO, ENTERPRISE }

    private boolean enabled = true;
    private int freeLimit = 100;
    private int proLimit = 1000;
    private int enterpriseLimit = 10000;
    private long windowSeconds = 60;
    private List<String> pathPatterns = List.of("/api/v1/**");
    private Map<String, Tier> tenantTiers = new HashMap<>();

    public int limitFor(Tier tier) {
        return switch (tier) {
            case FREE -> freeLimit;
            case PRO -> proLimit;
            case ENTERPRISE -> enterpriseLimit;
        };
    }

    public Tier tierFor(String tenantId) {
        return tenantTiers.getOrDefault(tenantId, Tier.FREE);
    }

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public int getFreeLimit() { return freeLimit; }
    public void setFreeLimit(int v) { this.freeLimit = v; }
    public int getProLimit() { return proLimit; }
    public void setProLimit(int v) { this.proLimit = v; }
    public int getEnterpriseLimit() { return enterpriseLimit; }
    public void setEnterpriseLimit(int v) { this.enterpriseLimit = v; }
    public long getWindowSeconds() { return windowSeconds; }
    public void setWindowSeconds(long v) { this.windowSeconds = v; }
    public List<String> getPathPatterns() { return pathPatterns; }
    public void setPathPatterns(List<String> v) { this.pathPatterns = v; }
    public Map<String, Tier> getTenantTiers() { return tenantTiers; }
    public void setTenantTiers(Map<String, Tier> v) { this.tenantTiers = v; }
}
