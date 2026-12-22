package com.thewings.orchi.security;

import java.time.Instant;

/**
 * A signed access token and the instant it expires.
 *
 * @param token the compact JWT
 * @param expiresAt its {@code exp} claim
 */
public record IssuedAccessToken(String token, Instant expiresAt) {}
