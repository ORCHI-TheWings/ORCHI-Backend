package com.thewings.orci.common;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** OpenAPI document configuration. */
@Configuration
public class OpenApiConfig {

  public static final String BEARER = "bearerAuth";

  /**
   * Declares the Bearer JWT scheme so Swagger UI's "Authorize" button and generated clients know
   * about it.
   */
  @Bean
  public OpenAPI openApi() {
    return new OpenAPI()
        .info(new Info().title("ORCI Backend API").version("v1"))
        .components(
            new Components()
                .addSecuritySchemes(
                    BEARER,
                    new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP)
                        .scheme("bearer")
                        .bearerFormat("JWT")))
        .addSecurityItem(new SecurityRequirement().addList(BEARER));
  }
}
