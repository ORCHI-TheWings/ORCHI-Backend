package com.thewings.orchi.account;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

/**
 * Users. Emails are passed in their stored form, {@link User#normalizeEmail}.
 *
 * <p>Every change of a user row (profile, password, withdrawal) locks the row with {@link
 * #findByIdForUpdate}; token issuing locks it shared ({@link #findByEmailForShare}, {@link
 * #findByIdForShare}). So a password change or a withdrawal never overlaps a login or a refresh,
 * and revoking all refresh tokens of the user cannot miss one issued at the same time.
 */
public interface UserRepository extends JpaRepository<User, UUID> {

  /** Reports whether an account uses {@code email}. */
  boolean existsByEmail(String email);

  /** Returns the account that uses {@code email}, as a page of at most one user. */
  Page<User> findByEmail(String email, Pageable pageable);

  /** Returns the account status of {@code userId}, or empty when no user has this ID. */
  @Query("select u.accountStatus from User u where u.id = :userId")
  Optional<AccountStatus> findAccountStatusById(UUID userId);

  /** Returns the account that uses {@code email}, locked against changes until commit. */
  @Lock(LockModeType.PESSIMISTIC_READ)
  @Query("select u from User u where u.email = :email")
  Optional<User> findByEmailForShare(String email);

  /** Returns the user, locked against changes until commit. */
  @Lock(LockModeType.PESSIMISTIC_READ)
  @Query("select u from User u where u.id = :userId")
  Optional<User> findByIdForShare(UUID userId);

  /** Returns the user, locked exclusively until commit. */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select u from User u where u.id = :userId")
  Optional<User> findByIdForUpdate(UUID userId);
}
