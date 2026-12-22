package com.thewings.orchi.account;

import com.thewings.orchi.common.web.MaxUtf8Bytes;
import jakarta.validation.constraints.NotBlank;

/**
 * Body of {@code POST /users/{userId}/change-password}.
 *
 * @param currentPassword the password in use
 * @param newPassword the password to use from now on; at most 72 bytes in UTF-8
 */
public record ChangePasswordRequest(
    @NotBlank String currentPassword, @NotBlank @MaxUtf8Bytes(72) String newPassword) {}
