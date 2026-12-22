package com.thewings.orchi.account;

import com.thewings.orchi.security.AccessTokenService;
import com.thewings.orchi.security.IssuedAccessToken;
import com.thewings.orchi.security.JwtProperties;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Issues a token pair: an access token and a new stored refresh token. */
@Component
class TokenIssuer {

  private final AccessTokenService accessTokens;
  private final RefreshTokenRepository refreshTokens;
  private final Duration refreshTtl;

  TokenIssuer(
      AccessTokenService accessTokens,
      RefreshTokenRepository refreshTokens,
      JwtProperties properties) {
    this.accessTokens = accessTokens;
    this.refreshTokens = refreshTokens;
    this.refreshTtl = properties.refreshTtl();
  }

  /** Issues a pair for {@code userId} in the caller's transaction. */
  TokenResponse issue(UUID userId, Instant now) {
    IssuedAccessToken access = accessTokens.issue(userId);
    String refresh = RefreshTokenValues.next();
    refreshTokens.save(
        new RefreshToken(userId, RefreshTokenValues.hash(refresh), now.plus(refreshTtl), now));
    return new TokenResponse(access.token(), access.expiresAt(), refresh);
  }
}
