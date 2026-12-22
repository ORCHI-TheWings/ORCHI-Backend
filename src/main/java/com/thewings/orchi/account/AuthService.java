package com.thewings.orchi.account;

import com.thewings.orchi.common.error.ApiErrorCode;
import com.thewings.orchi.common.error.DomainException;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Login, token refresh and logout ({@code /auth}). */
@Service
public class AuthService {

  private final UserRepository users;
  private final RefreshTokenRepository refreshTokens;
  private final TokenIssuer tokenIssuer;
  private final PasswordEncoder passwordEncoder;
  private final Clock clock;

  /**
   * Hash compared when no account matches, so that an unknown email costs as much as a wrong
   * password.
   */
  private final String unknownUserHash;

  AuthService(
      UserRepository users,
      RefreshTokenRepository refreshTokens,
      TokenIssuer tokenIssuer,
      PasswordEncoder passwordEncoder,
      Clock clock) {
    this.users = users;
    this.refreshTokens = refreshTokens;
    this.tokenIssuer = tokenIssuer;
    this.passwordEncoder = passwordEncoder;
    this.clock = clock;
    this.unknownUserHash = passwordEncoder.encode(RefreshTokenValues.next());
  }

  /**
   * Issues a token pair for valid credentials.
   *
   * @throws DomainException {@code 401 INVALID_CREDENTIALS} for an unknown email or a wrong
   *     password alike; withdrawn accounts have no email and cannot log in
   */
  @Transactional
  public TokenResponse login(LoginRequest request) {
    Optional<User> user = users.findByEmailForShare(User.normalizeEmail(request.email()));
    String hash = user.map(User::getPasswordHash).orElse(unknownUserHash);
    boolean matches = passwordEncoder.matches(request.password(), hash);
    if (user.isEmpty() || !matches || !user.get().isActive()) {
      throw new DomainException(ApiErrorCode.INVALID_CREDENTIALS);
    }
    return tokenIssuer.issue(user.get().getId(), clock.instant());
  }

  /**
   * Revokes a usable refresh token and issues a new pair for its user.
   *
   * <p>When two requests use the same token at once, exactly one of them succeeds.
   *
   * @throws DomainException {@code 401 INVALID_REFRESH_TOKEN} for an unknown, revoked or expired
   *     token, or a token of an account that is no longer active
   */
  @Transactional
  public TokenResponse refreshToken(RefreshTokenRequest request) {
    Instant now = clock.instant();
    RefreshToken token =
        refreshTokens
            .findByTokenHash(RefreshTokenValues.hash(request.refreshToken()))
            .filter(candidate -> candidate.isUsableAt(now))
            .orElseThrow(AuthService::invalidRefreshToken);
    UUID userId = token.getUserId();
    users
        .findByIdForShare(userId)
        .filter(User::isActive)
        .orElseThrow(AuthService::invalidRefreshToken);
    if (refreshTokens.revokeIfUsable(token.getId(), now) == 0) {
      throw invalidRefreshToken();
    }
    return tokenIssuer.issue(userId, now);
  }

  /**
   * Revokes {@code refreshToken} if it is a token of the caller. Anything else, including someone
   * else's token or an unknown value, changes nothing.
   */
  @Transactional
  public void logout(UUID callerId, RefreshTokenRequest request) {
    refreshTokens.revokeOwned(
        RefreshTokenValues.hash(request.refreshToken()), callerId, clock.instant());
  }

  private static DomainException invalidRefreshToken() {
    return new DomainException(ApiErrorCode.INVALID_REFRESH_TOKEN);
  }
}
