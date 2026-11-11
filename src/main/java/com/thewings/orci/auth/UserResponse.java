package com.thewings.orci.auth;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.thewings.orci.user.User;
import io.swagger.v3.oas.annotations.media.Schema;

/** Public view of a user. */
public record UserResponse(
    @Schema(requiredMode = REQUIRED) Long id, @Schema(requiredMode = REQUIRED) String email) {

  /** Maps a user entity to its public view. */
  public static UserResponse from(User user) {
    return new UserResponse(user.getId(), user.getEmail());
  }
}
