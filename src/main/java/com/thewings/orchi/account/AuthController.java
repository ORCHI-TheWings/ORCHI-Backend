package com.thewings.orchi.account;

import com.thewings.orchi.common.web.ApiPaths;
import com.thewings.orchi.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Authentication operations, {@code /api/v1/auth} (specification §5.0). */
@Tag(name = "인증")
@RestController
@RequestMapping(ApiPaths.V1)
public class AuthController {

  private final AuthService authService;

  AuthController(AuthService authService) {
    this.authService = authService;
  }

  /** {@code login} ({@code ANONYMOUS}): issues a token pair for an email and a password. */
  @SecurityRequirements
  @PostMapping("/auth/login")
  public TokenResponse login(@Valid @RequestBody LoginRequest request) {
    return authService.login(request);
  }

  /** {@code refreshToken} ({@code ANONYMOUS}): replaces a refresh token with a new token pair. */
  @SecurityRequirements
  @PostMapping("/auth/refresh")
  public TokenResponse refreshToken(@Valid @RequestBody RefreshTokenRequest request) {
    return authService.refreshToken(request);
  }

  /** {@code logout} ({@code AUTHENTICATED}): revokes one of the caller's refresh tokens. */
  @PostMapping("/auth/logout")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void logout(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @Valid @RequestBody RefreshTokenRequest request) {
    authService.logout(caller.userId(), request);
  }
}
