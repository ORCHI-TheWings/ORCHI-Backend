package com.thewings.orchi.account;

import com.thewings.orchi.common.web.TimeZoneId;
import jakarta.validation.constraints.Pattern;

/**
 * Body of {@code PATCH /users/{userId}}. Only the fields present change.
 *
 * @param displayName new display name; not blank
 * @param timezone new IANA time zone
 */
public record UserUpdateRequest(
    @Pattern(regexp = "(?s).*\\S.*", message = "must not be blank") String displayName,
    @TimeZoneId String timezone) {}
