package com.thewings.orchi.account;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

/**
 * Schema {@code UserSummary}: the fields of a user that other users see.
 *
 * @param userId the user
 * @param displayName display name, not unique
 */
@Schema(name = "UserSummary")
public record UserSummaryResponse(UUID userId, String displayName) implements UserView {

  /** Returns the summary of {@code user}. */
  public static UserSummaryResponse of(User user) {
    return new UserSummaryResponse(user.getId(), user.getDisplayName());
  }
}
