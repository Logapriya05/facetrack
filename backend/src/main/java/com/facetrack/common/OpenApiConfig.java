package com.facetrack.common;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;

/** Public API description at /v3/api-docs and /swagger-ui.html. The internal contract is docs/internal-contract.md. */
@Configuration
public class OpenApiConfig {
    @Bean
    OpenAPI faceTrackApi() {
        return new OpenAPI()
                .info(new Info().title("FaceTrack API").version("v1").description("""
                        Sign in with POST /api/v1/auth/login and send the token as a bearer token. \
                        Errors are application/problem+json with a stable "code"."""))
                .components(new Components().addSecuritySchemes("bearer",
                        new SecurityScheme().type(SecurityScheme.Type.HTTP).scheme("bearer").bearerFormat("JWT")))
                .addSecurityItem(new SecurityRequirement().addList("bearer"));
    }
}
