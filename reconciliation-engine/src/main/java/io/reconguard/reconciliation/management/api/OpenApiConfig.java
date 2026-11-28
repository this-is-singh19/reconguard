package io.reconguard.reconciliation.management.api;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** D3: OpenAPI metadata. Docs at /v3/api-docs and /swagger-ui.html (open; no data is served there). */
@Configuration
public class OpenApiConfig {

    @Bean
    OpenAPI reconGuardOpenApi() {
        return new OpenAPI()
                .info(new Info().title("ReconGuard Management API").version("v1")
                        .description("Tenant-scoped reconciliation views and known-issue catalogue. Errors are RFC 7807 problem+json."))
                .components(new Components().addSecuritySchemes("bearerAuth",
                        new SecurityScheme().type(SecurityScheme.Type.HTTP).scheme("bearer").bearerFormat("JWT")));
    }
}
