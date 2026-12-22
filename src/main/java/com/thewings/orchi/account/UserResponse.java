package com.thewings.orchi.account;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

/**
 * Schema {@code User}: the user as the user themself sees it. Never contains the password.
 *
 * @param userId the user
 * @param email login ID; {@code null} after withdrawal
 * @param displayName display name, not unique
 * @param accountStatus {@code ACTIVE} or {@code WITHDRAWN}
 * @param timezone IANA time zone
 */
@Schema(name = "User")
public record UserResponse(
    UUID userId, String email, String displayName, AccountStatus accountStatus, String timezone)
    implements UserView {

  /** Returns the response of {@code user}. */
  public static UserResponse of(User user) {
    return new UserResponse(
        user.getId(),
        user.getEmail(),
        user.getDisplayName(),
        user.getAccountStatus(),
        user.getTimezone());
  }
}
