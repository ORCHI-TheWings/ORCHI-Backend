package com.thewings.orci.auth;

import jakarta.validation.constraints.NotBlank;

/** Login request body. */
public record LoginRequest(@NotBlank String email, @NotBlank String password) {}
