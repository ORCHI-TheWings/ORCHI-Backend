package com.thewings.orci.account;

import com.thewings.orci.common.page.PageParams;
import com.thewings.orci.common.web.ApiPaths;
import com.thewings.orci.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** User operations, {@code /api/v1/users} (specification §5.1). */
@Tag(name = "계정")
@RestController
@RequestMapping(ApiPaths.V1)
public class UserController {

  private final UserService userService;

  UserController(UserService userService) {
    this.userService = userService;
  }

  /** {@code listUsers} ({@code ANY_LEADER}): finds the account with exactly this email. */
  @GetMapping("/users")
  public UserSummaryPage listUsers(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @RequestParam @NotBlank String email,
      @RequestParam(defaultValue = PageParams.DEFAULT_PAGE) @PositiveOrZero int page,
      @RequestParam(defaultValue = PageParams.DEFAULT_SIZE) @Positive int size) {
    return userService.listUsers(caller.userId(), email, page, size);
  }

  /** {@code createUser} ({@code ANONYMOUS}): signs up. */
  @SecurityRequirements
  @PostMapping("/users")
  @ResponseStatus(HttpStatus.CREATED)
  public ResponseEntity<UserResponse> createUser(@Valid @RequestBody UserCreateRequest request) {
    UserResponse user = userService.createUser(request);
    return ResponseEntity.created(ApiPaths.location("/users/{userId}", user.userId())).body(user);
  }

  /**
   * {@code getUser} ({@code AUTHENTICATED}): the whole user for the user themself, otherwise only
   * {@code userId} and {@code displayName}.
   */
  @GetMapping("/users/{userId}")
  @ApiResponse(
      responseCode = "200",
      description = "본인이면 User, 아니면 UserSummary",
      content = @Content(schema = @Schema(oneOf = {UserResponse.class, UserSummaryResponse.class})))
  public UserView getUser(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID userId) {
    return userService.getUser(caller.userId(), userId);
  }

  /** {@code updateUser} ({@code SELF}): changes the display name and the time zone. */
  @PatchMapping("/users/{userId}")
  public UserResponse updateUser(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID userId,
      @Valid @RequestBody UserUpdateRequest request) {
    return userService.updateUser(caller.userId(), userId, request);
  }

  /** {@code withdrawUser} ({@code SELF}): withdraws the account. */
  @PostMapping("/users/{userId}/withdraw")
  public UserResponse withdrawUser(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID userId) {
    return userService.withdrawUser(caller.userId(), userId);
  }

  /** {@code changePassword} ({@code SELF}): replaces the password and returns a new token pair. */
  @PostMapping("/users/{userId}/change-password")
  public TokenResponse changePassword(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID userId,
      @Valid @RequestBody ChangePasswordRequest request) {
    return userService.changePassword(caller.userId(), userId, request);
  }
}
