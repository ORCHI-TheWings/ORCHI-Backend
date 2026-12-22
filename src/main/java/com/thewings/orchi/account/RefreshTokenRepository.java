package com.thewings.orchi.account;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

/**
 * Refresh tokens, found by the hash of their value.
 *
 * <p>Revocations are conditional updates: of two transactions that revoke the same token, the
 * second waits for the row lock of the first and then matches no row, so exactly one of them sees
 * {@code 1}.
 */
public interface RefreshTokenRepository extends JpaRepository<RefreshToken, UUID> {

  /** Returns the token whose value hashes to {@code tokenHash}. */
  Optional<RefreshToken> findByTokenHash(String tokenHash);

  /**
   * Revokes the token if it is neither revoked nor expired.
   *
   * @return 1 if this call revoked it, 0 otherwise
   */
  @Modifying
  @Query(
      "update RefreshToken t set t.revokedAt = :now"
          + " where t.id = :tokenId and t.revokedAt is null and t.expiresAt > :now")
  int revokeIfUsable(UUID tokenId, Instant now);

  /**
   * Revokes the token if it belongs to {@code userId} and is not revoked yet.
   *
   * @return the number of revoked tokens, 0 or 1
   */
  @Modifying
  @Query(
      "update RefreshToken t set t.revokedAt = :now"
          + " where t.tokenHash = :tokenHash and t.userId = :userId and t.revokedAt is null")
  int revokeOwned(String tokenHash, UUID userId, Instant now);

  /**
   * Revokes every token of {@code userId} that is not revoked yet.
   *
   * @return the number of revoked tokens
   */
  @Modifying
  @Query(
      "update RefreshToken t set t.revokedAt = :now"
          + " where t.userId = :userId and t.revokedAt is null")
  int revokeAllOf(UUID userId, Instant now);
}
