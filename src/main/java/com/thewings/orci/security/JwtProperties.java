package com.thewings.orci.security;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Token settings, {@code orci.jwt.*}.
 *
 * @param secret HMAC key of the access tokens; at least 32 bytes. Set it with {@code JWT_SECRET} in
 *     every shared or deployed environment
 * @param accessTtl lifetime of an access token (JWT)
 * @param refreshTtl lifetime of a refresh token (opaque, stored as a hash)
 */
@Validated
@ConfigurationProperties("orci.jwt")
public record JwtProperties(
    @NotBlank String secret, @NotNull Duration accessTtl, @NotNull Duration refreshTtl) {}
