package io.reconguard.reconciliation.tenant;

import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.orm.jpa.JpaTransactionManager;

/**
 * G1.7: installs {@link TenantRlsJpaDialect} on the JPA transaction manager. A post-processor is used (instead of a
 * transaction-manager customizer) because the manager takes the entity manager factory's dialect after customizers
 * run; the post-processor applies after initialization, so ours wins.
 * Disable with {@code reconguard.tenancy.rls.enabled=false}.
 */
@Configuration
@ConditionalOnProperty(name = "reconguard.tenancy.rls.enabled", havingValue = "true", matchIfMissing = true)
public class TenantRlsConfig {

    @Bean
    static BeanPostProcessor tenantRlsDialectInstaller() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String beanName) {
                if (bean instanceof JpaTransactionManager tm) {
                    tm.setJpaDialect(new TenantRlsJpaDialect());
                }
                return bean;
            }
        };
    }
}
