package com.thewings.orchi.account;

import jakarta.validation.constraints.NotBlank;

/**
 * Body of {@code POST /auth/login}.
 *
 * @param email login ID; compared in lower case
 * @param password the password
 */
public record LoginRequest(@NotBlank String email, @NotBlank String password) {}
