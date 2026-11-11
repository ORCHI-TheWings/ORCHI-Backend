package com.thewings.orci.auth;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.swagger.v3.oas.annotations.media.Schema;

/** Access token issued on login. */
public record TokenResponse(
    @Schema(requiredMode = REQUIRED) String accessToken,
    @Schema(requiredMode = REQUIRED, allowableValues = "Bearer") String tokenType,
    @Schema(requiredMode = REQUIRED, description = "Seconds until expiry") long expiresIn) {

  /** Creates a Bearer token response. */
  public static TokenResponse bearer(String accessToken, long expiresIn) {
    return new TokenResponse(accessToken, "Bearer", expiresIn);
  }
}
