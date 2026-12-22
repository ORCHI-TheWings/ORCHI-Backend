package com.thewings.orchi.security;

import com.thewings.orchi.common.web.MinUtf8Bytes;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Token settings, {@code orchi.jwt.*}.
 *
 * <p>The secret has no default: {@code application.yml} reads it from {@code JWT_SECRET}, and the
 * application does not start when it is missing, blank or shorter than {@value #MIN_SECRET_BYTES}
 * bytes, so that no deployment signs tokens with a key known from the source.
 *
 * @param secret HMAC key of the access tokens, at least {@value #MIN_SECRET_BYTES} bytes in UTF-8
 * @param accessTtl lifetime of an access token (JWT)
 * @param refreshTtl lifetime of a refresh token (opaque, stored as a hash)
 */
@Validated
@ConfigurationProperties("orchi.jwt")
public record JwtProperties(
    @NotBlank @MinUtf8Bytes(JwtProperties.MIN_SECRET_BYTES) String secret,
    @NotNull Duration accessTtl,
    @NotNull Duration refreshTtl) {

  /** Smallest secret, in bytes: HS256 needs a key of at least 256 bits. */
  public static final int MIN_SECRET_BYTES = 32;
}
