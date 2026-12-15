package com.thewings.orci.security;

import java.util.UUID;

/**
 * Principal of a request with a valid access token of an active account.
 *
 * <p>Controllers receive it with {@code @AuthenticationPrincipal AuthenticatedUser caller}.
 *
 * @param userId the requester
 */
public record AuthenticatedUser(UUID userId) {}
