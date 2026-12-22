package com.thewings.orchi.account;

import jakarta.validation.constraints.NotBlank;

/**
 * Body of {@code POST /auth/refresh} and {@code POST /auth/logout}.
 *
 * @param refreshToken an opaque refresh token; for logout, one of the caller's own
 */
public record RefreshTokenRequest(@NotBlank String refreshToken) {}
