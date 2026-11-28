package io.reconguard.reconciliation.ratelimit;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
@EnableConfigurationProperties(RateLimitProperties.class)
public class RateLimitConfig implements WebMvcConfigurer {

    private final RateLimiter limiter;
    private final RateLimitProperties props;

    public RateLimitConfig(RateLimiter limiter, RateLimitProperties props) {
        this.limiter = limiter;
        this.props = props;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        // Runs late so a tenant interceptor registered with default order has already set TenantContext.
        registry.addInterceptor(new RateLimitInterceptor(limiter, props))
                .addPathPatterns(props.getPathPatterns().toArray(String[]::new))
                .order(Ordered.LOWEST_PRECEDENCE - 10);
    }
}
