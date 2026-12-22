package com.thewings.orchi.account;

import com.thewings.orchi.common.web.MaxUtf8Bytes;
import com.thewings.orchi.common.web.TimeZoneId;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;

/**
 * Body of {@code POST /users} (sign-up).
 *
 * @param email login ID and search key; stored in lower case and unique among accounts
 * @param password the password; at most 72 bytes in UTF-8, the most that BCrypt hashes
 * @param displayName display name, not unique
 * @param timezone IANA time zone; {@code Asia/Seoul} when omitted
 */
public record UserCreateRequest(
    @NotBlank @Email String email,
    @NotBlank @MaxUtf8Bytes(72) String password,
    @NotBlank String displayName,
    @TimeZoneId String timezone) {}
