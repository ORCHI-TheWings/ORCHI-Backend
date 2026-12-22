package com.thewings.orchi.common.web;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * OpenAPI document served at {@code /v3/api-docs}.
 *
 * <p>Every operation requires the Bearer access token unless it declares an empty
 * {@code @SecurityRequirements}, as the public operations do.
 */
@Configuration(proxyBeanMethods = false)
public class OpenApiConfig {

  /** Name of the security scheme, as in the specification. */
  public static final String BEARER = "bearerAuth";

  /** Declares the document metadata and the Bearer JWT scheme. */
  @Bean
  public OpenAPI openApi() {
    return new OpenAPI()
        .info(new Info().title("합주온 API").version("1.2.0"))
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
