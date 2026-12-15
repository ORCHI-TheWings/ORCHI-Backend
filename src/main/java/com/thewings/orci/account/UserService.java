package com.thewings.orci.account;

import com.thewings.orci.account.spi.LeaderDirectory;
import com.thewings.orci.account.spi.WithdrawalHook;
import com.thewings.orci.common.error.ApiErrorCode;
import com.thewings.orci.common.error.DatabaseConstraints;
import com.thewings.orci.common.error.DomainException;
import com.thewings.orci.common.error.HttpProblem;
import com.thewings.orci.common.page.PageMeta;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * User operations ({@code /users}).
 *
 * <p>Operations with the {@code SELF} permission answer {@code 404} for an unknown {@code userId}
 * and {@code 403} for another existing user, in that order.
 */
@Service
public class UserService {

  /** Unique index on {@code users.email}, see the baseline migration. */
  private static final String EMAIL_INDEX = "ux_users_email";

  private final UserRepository users;
  private final RefreshTokenRepository refreshTokens;
  private final TokenIssuer tokenIssuer;
  private final PasswordEncoder passwordEncoder;
  private final Clock clock;
  private final ObjectProvider<LeaderDirectory> leaderDirectories;
  private final ObjectProvider<WithdrawalHook> withdrawalHooks;

  UserService(
      UserRepository users,
      RefreshTokenRepository refreshTokens,
      TokenIssuer tokenIssuer,
      PasswordEncoder passwordEncoder,
      Clock clock,
      ObjectProvider<LeaderDirectory> leaderDirectories,
      ObjectProvider<WithdrawalHook> withdrawalHooks) {
    this.users = users;
    this.refreshTokens = refreshTokens;
    this.tokenIssuer = tokenIssuer;
    this.passwordEncoder = passwordEncoder;
    this.clock = clock;
    this.leaderDirectories = leaderDirectories;
    this.withdrawalHooks = withdrawalHooks;
  }

  /**
   * Finds the account with exactly this email ({@code ANY_LEADER}).
   *
   * @throws DomainException {@code 403} when the caller has no active LEADER membership
   */
  @Transactional(readOnly = true)
  public UserSummaryPage listUsers(UUID callerId, String email, int page, int size) {
    if (leaderDirectories.orderedStream().noneMatch(leaders -> leaders.isAnyLeader(callerId))) {
      throw new DomainException(HttpProblem.FORBIDDEN);
    }
    Page<User> found =
        users.findByEmail(
            User.normalizeEmail(email), PageRequest.of(page, size, Sort.by(Sort.Order.asc("id"))));
    return new UserSummaryPage(
        found.getContent().stream().map(UserSummaryResponse::of).toList(), PageMeta.of(found));
  }

  /**
   * Signs up a new active account.
   *
   * @throws DomainException {@code 409 EMAIL_ALREADY_REGISTERED} when another account uses the
   *     email, also when a concurrent sign-up took it first
   */
  @Transactional
  public UserResponse createUser(UserCreateRequest request) {
    String email = User.normalizeEmail(request.email());
    if (users.existsByEmail(email)) {
      throw new DomainException(ApiErrorCode.EMAIL_ALREADY_REGISTERED);
    }
    User user =
        new User(
            email,
            passwordEncoder.encode(request.password()),
            request.displayName(),
            request.timezone() == null ? User.DEFAULT_TIMEZONE : request.timezone(),
            clock.instant());
    try {
      users.saveAndFlush(user);
    } catch (DataIntegrityViolationException exception) {
      if (DatabaseConstraints.violated(exception, EMAIL_INDEX)) {
        throw new DomainException(ApiErrorCode.EMAIL_ALREADY_REGISTERED);
      }
      throw exception;
    }
    return UserResponse.of(user);
  }

  /**
   * Returns the whole user to the user themself and the summary to anyone else ({@code
   * AUTHENTICATED}).
   *
   * @throws DomainException {@code 404} when no user has this ID
   */
  @Transactional(readOnly = true)
  public UserView getUser(UUID callerId, UUID userId) {
    User user =
        users.findById(userId).orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
    return user.getId().equals(callerId) ? UserResponse.of(user) : UserSummaryResponse.of(user);
  }

  /** Changes the display name and time zone that the request contains ({@code SELF}). */
  @Transactional
  public UserResponse updateUser(UUID callerId, UUID userId, UserUpdateRequest request) {
    User user = lockSelf(callerId, userId);
    if (request.displayName() != null) {
      user.changeDisplayName(request.displayName());
    }
    if (request.timezone() != null) {
      user.changeTimezone(request.timezone());
    }
    return UserResponse.of(user);
  }

  /**
   * Withdraws the account ({@code SELF}): every {@link WithdrawalHook} may reject it, then the
   * account is cleared, all its refresh tokens are revoked and the hooks record the withdrawal.
   * Access tokens already issued stop working because the account is no longer active.
   */
  @Transactional
  public UserResponse withdrawUser(UUID callerId, UUID userId) {
    User user = lockSelf(callerId, userId);
    withdrawalHooks.orderedStream().forEach(hook -> hook.check(userId));
    Instant now = clock.instant();
    user.withdraw(now);
    refreshTokens.revokeAllOf(userId, now);
    withdrawalHooks.orderedStream().forEach(hook -> hook.onWithdrawn(userId, now));
    return UserResponse.of(user);
  }

  /**
   * Replaces the password ({@code SELF}), revokes every refresh token of the user and issues a new
   * pair.
   *
   * @throws DomainException {@code 401 INVALID_CREDENTIALS} when the current password is wrong
   */
  @Transactional
  public TokenResponse changePassword(UUID callerId, UUID userId, ChangePasswordRequest request) {
    User user = lockSelf(callerId, userId);
    if (!passwordEncoder.matches(request.currentPassword(), user.getPasswordHash())) {
      throw new DomainException(ApiErrorCode.INVALID_CREDENTIALS);
    }
    Instant now = clock.instant();
    user.changePasswordHash(passwordEncoder.encode(request.newPassword()));
    refreshTokens.revokeAllOf(userId, now);
    return tokenIssuer.issue(userId, now);
  }

  /**
   * Returns the caller's own row, locked exclusively, for a {@code SELF} operation on {@code
   * userId}.
   */
  private User lockSelf(UUID callerId, UUID userId) {
    if (!userId.equals(callerId)) {
      throw new DomainException(
          users.existsById(userId) ? HttpProblem.FORBIDDEN : HttpProblem.NOT_FOUND);
    }
    User user =
        users
            .findByIdForUpdate(userId)
            .orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
    if (!user.isActive()) {
      // Withdrawn by a concurrent request after the access token was checked.
      throw new DomainException(ApiErrorCode.ACCOUNT_WITHDRAWN);
    }
    return user;
  }
}
