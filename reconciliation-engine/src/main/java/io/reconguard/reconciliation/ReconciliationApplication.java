package io.reconguard.reconciliation;

import io.reconguard.reconciliation.config.MatchingToleranceConfig;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurationExcludeFilter;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.context.TypeExcludeFilter;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * The engine has no dependency on :ai-diagnostic-worker (A2.5). The AI packages are still excluded from the scan
 * as a guard in case the worker is ever put on the classpath (e.g. a test or a future shared jar). The engine
 * publishes failures to the shared topic and the AI worker consumes them in its own app (AiWorkerApplication).
 *
 * Declared as @SpringBootConfiguration + @EnableAutoConfiguration rather than @SpringBootApplication: that meta-annotation
 * carries its own unfiltered @ComponentScan, which Spring applies alongside an explicit one. The Boot default filters
 * (TypeExcludeFilter, AutoConfigurationExcludeFilter) are repeated here to keep the same scan behaviour.
 */
@SpringBootConfiguration
@EnableAutoConfiguration
@ComponentScan(
        basePackages = "io.reconguard",
        excludeFilters = {
                @ComponentScan.Filter(type = FilterType.CUSTOM, classes = TypeExcludeFilter.class),
                @ComponentScan.Filter(type = FilterType.CUSTOM, classes = AutoConfigurationExcludeFilter.class),
                @ComponentScan.Filter(type = FilterType.REGEX, pattern = {
                        // AiWorkerApplication lives in the scanned root package and would otherwise scan everything.
                        "io\\.reconguard\\.AiWorkerApplication",
                        "io\\.reconguard\\.ai\\..*",
                        "io\\.reconguard\\.health\\..*",
                        "io\\.reconguard\\.controller\\..*"
                })
        }
)
@EntityScan(basePackages = "io.reconguard.reconciliation")
@EnableJpaRepositories(basePackages = "io.reconguard.reconciliation")
@EnableConfigurationProperties({MatchingToleranceConfig.class, io.reconguard.reconciliation.config.WindowProperties.class,
        io.reconguard.reconciliation.anomaly.AnomalyProperties.class})
@EnableScheduling
public class ReconciliationApplication {
    public static void main(String[] args) {
        SpringApplication.run(ReconciliationApplication.class, args);
    }
}
