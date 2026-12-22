package com.thewings.orchi.security;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Cross-origin settings, {@code orchi.cors.*}.
 *
 * @param allowedOrigins exact origins (scheme, host and port) of the web clients allowed to call
 *     the API from a browser; {@code application.yml} reads them from the comma-separated {@code
 *     CORS_ALLOWED_ORIGINS}
 */
@Validated
@ConfigurationProperties("orchi.cors")
public record CorsProperties(@NotEmpty List<@NotBlank String> allowedOrigins) {}
