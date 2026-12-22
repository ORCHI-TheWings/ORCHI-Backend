package com.thewings.orchi.account;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;

/**
 * A new token pair: login, refresh and password change.
 *
 * @param accessToken short-lived JWT, sent as {@code Authorization: Bearer <accessToken>}
 * @param accessTokenExpiresAt expiry of the access token, UTC
 * @param refreshToken opaque token for {@code POST /auth/refresh}; replaced on every use
 */
@Schema(name = "TokenResponse")
public record TokenResponse(
    String accessToken, Instant accessTokenExpiresAt, String refreshToken) {}
