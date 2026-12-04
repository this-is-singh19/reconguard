package io.reconguard.reconciliation.management.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.Map;

/**
 * G5.2: if a management route declares a {@code {tenantId}} path variable, it must equal the verified JWT
 * {@code tenantId} claim. A mismatch throws {@link AccessDeniedException}, rendered as 403 problem+json by
 * {@code ManagementProblemAdvice}. Routes without the variable are unaffected (tenant still comes from the JWT only, D1).
 */
@Configuration
public class TenantPathGuard implements WebMvcConfigurer {

    public static final String PATH_VARIABLE = "tenantId";

    private final AuthenticatedTenant authenticatedTenant;

    public TenantPathGuard(AuthenticatedTenant authenticatedTenant) {
        this.authenticatedTenant = authenticatedTenant;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {
            @Override
            @SuppressWarnings("unchecked")
            public boolean preHandle(HttpServletRequest req, HttpServletResponse res, Object handler) {
                Map<String, String> vars = (Map<String, String>) req.getAttribute(
                        HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
                if (vars == null || !vars.containsKey(PATH_VARIABLE)) {
                    return true;
                }
                if (!vars.get(PATH_VARIABLE).equals(authenticatedTenant.currentTenantId())) {
                    throw new AccessDeniedException("Path tenantId does not match the token tenantId claim");
                }
                return true;
            }
        }).addPathPatterns("/api/**");
    }
}
