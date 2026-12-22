package com.thewings.orchi.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.JwtParser;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.Optional;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.springframework.stereotype.Component;

/**
 * Issues and verifies access tokens: HS256 JWTs with the user ID as {@code sub}.
 *
 * <p>Both directions read the time from the application {@link Clock}, so an access token expires
 * {@code orchi.jwt.access-ttl} after it was issued by that clock.
 */
@Component
public class AccessTokenService {

  private static final String ISSUER = "orchi";

  private final SecretKey key;
  private final Duration ttl;
  private final Clock clock;
  private final JwtParser parser;

  /**
   * Creates the service.
   *
   * @param properties token settings; the secret must be at least 32 bytes
   * @param clock application clock
   */
  public AccessTokenService(JwtProperties properties, Clock clock) {
    this.key = Keys.hmacShaKeyFor(properties.secret().getBytes(StandardCharsets.UTF_8));
    this.ttl = properties.accessTtl();
    this.clock = clock;
    this.parser =
        Jwts.parser()
            .verifyWith(key)
            .requireIssuer(ISSUER)
            .clock(() -> Date.from(clock.instant()))
            .build();
  }

  /** Issues an access token for {@code userId}, valid from now for the configured lifetime. */
  public IssuedAccessToken issue(UUID userId) {
    Instant issuedAt = clock.instant().truncatedTo(ChronoUnit.SECONDS);
    Instant expiresAt = issuedAt.plus(ttl);
    String token =
        Jwts.builder()
            .issuer(ISSUER)
            .subject(userId.toString())
            .issuedAt(Date.from(issuedAt))
            .expiration(Date.from(expiresAt))
            .signWith(key, Jwts.SIG.HS256)
            .compact();
    return new IssuedAccessToken(token, expiresAt);
  }

  /**
   * Returns the user of a valid access token.
   *
   * @param token a compact JWT from the {@code Authorization} header
   * @return the user ID, or empty when the token is malformed, forged, expired or not ours
   */
  public Optional<UUID> verify(String token) {
    try {
      Claims claims = parser.parseSignedClaims(token).getPayload();
      String subject = claims.getSubject();
      return subject == null ? Optional.empty() : Optional.of(UUID.fromString(subject));
    } catch (JwtException | IllegalArgumentException exception) {
      return Optional.empty();
    }
  }
}
