package com.thewings.orchi.account;

import com.thewings.orchi.common.id.Ids;
import com.thewings.orchi.common.id.UuidEntity;
import jakarta.persistence.AttributeOverride;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Opaque refresh token of a user. Only a hash of the token is stored.
 *
 * <p>A token is revoked when it is rotated, on logout, on password change and on withdrawal.
 */
@Entity
@Table(name = "refresh_token")
@AttributeOverride(name = "id", column = @Column(name = "token_id"))
public class RefreshToken extends UuidEntity {

  @Column(name = "user_id", nullable = false)
  private UUID userId;

  @Column(name = "token_hash", nullable = false)
  private String tokenHash;

  @Column(name = "expires_at", nullable = false)
  private Instant expiresAt;

  @Column(name = "revoked_at")
  private Instant revokedAt;

  @Column(name = "created_at", nullable = false)
  private Instant createdAt;

  /** For JPA. */
  protected RefreshToken() {}

  /**
   * Creates an unrevoked token.
   *
   * @param userId owner of the token
   * @param tokenHash hash of the opaque token value
   * @param expiresAt expiry time
   * @param createdAt issue time
   */
  public RefreshToken(UUID userId, String tokenHash, Instant expiresAt, Instant createdAt) {
    super(Ids.next());
    this.userId = Objects.requireNonNull(userId, "userId");
    this.tokenHash = Objects.requireNonNull(tokenHash, "tokenHash");
    this.expiresAt = Objects.requireNonNull(expiresAt, "expiresAt");
    this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
  }

  public UUID getUserId() {
    return userId;
  }

  public String getTokenHash() {
    return tokenHash;
  }

  public Instant getExpiresAt() {
    return expiresAt;
  }

  public Instant getRevokedAt() {
    return revokedAt;
  }

  public Instant getCreatedAt() {
    return createdAt;
  }

  /** Reports whether the token is neither revoked nor expired at {@code now}. */
  public boolean isUsableAt(Instant now) {
    return revokedAt == null && expiresAt.isAfter(now);
  }
}
