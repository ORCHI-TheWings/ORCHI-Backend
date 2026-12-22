package com.thewings.orchi.account;

import com.thewings.orchi.common.id.Ids;
import com.thewings.orchi.common.id.UuidEntity;
import jakarta.persistence.AttributeOverride;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;

/**
 * Registered user account.
 *
 * <p>The row is never deleted: withdrawal clears {@code email} and {@code passwordHash} and keeps
 * the row so that author and publisher references stay valid. The email is the login ID and the
 * only search key; it is stored in lower case and is unique among non-null values.
 */
@Entity
@Table(name = "users")
@AttributeOverride(name = "id", column = @Column(name = "user_id"))
public class User extends UuidEntity {

  /** Time zone used for daily practice totals unless the user picks another one. */
  public static final String DEFAULT_TIMEZONE = "Asia/Seoul";

  /** Display name that replaces the user's own one on withdrawal. */
  public static final String WITHDRAWN_DISPLAY_NAME = "탈퇴한 사용자";

  @Column(name = "email")
  private String email;

  @Column(name = "password_hash")
  private String passwordHash;

  @Column(name = "display_name", nullable = false)
  private String displayName;

  @Enumerated(EnumType.STRING)
  @Column(name = "account_status", nullable = false)
  private AccountStatus accountStatus;

  @Column(name = "timezone", nullable = false)
  private String timezone;

  @Column(name = "status_changed_at", nullable = false)
  private Instant statusChangedAt;

  /** For JPA. */
  protected User() {}

  /**
   * Creates an active account.
   *
   * @param email login ID; stored in lower case
   * @param passwordHash encoded password
   * @param displayName display name, not unique
   * @param timezone IANA time zone ID
   * @param now creation time, recorded as the start of the {@code ACTIVE} status
   */
  public User(String email, String passwordHash, String displayName, String timezone, Instant now) {
    super(Ids.next());
    this.email = normalizeEmail(Objects.requireNonNull(email, "email"));
    this.passwordHash = Objects.requireNonNull(passwordHash, "passwordHash");
    this.displayName = Objects.requireNonNull(displayName, "displayName");
    this.timezone = Objects.requireNonNull(timezone, "timezone");
    this.accountStatus = AccountStatus.ACTIVE;
    this.statusChangedAt = Objects.requireNonNull(now, "now");
  }

  public String getEmail() {
    return email;
  }

  public String getPasswordHash() {
    return passwordHash;
  }

  public String getDisplayName() {
    return displayName;
  }

  public AccountStatus getAccountStatus() {
    return accountStatus;
  }

  public String getTimezone() {
    return timezone;
  }

  public Instant getStatusChangedAt() {
    return statusChangedAt;
  }

  /**
   * Returns the stored form of an email: lower case. Lookups by email use the same form.
   *
   * @param email an email as the client sent it
   */
  public static String normalizeEmail(String email) {
    return email.toLowerCase(Locale.ROOT);
  }

  /** Reports whether the account is {@code ACTIVE}. */
  public boolean isActive() {
    return accountStatus == AccountStatus.ACTIVE;
  }

  /** Replaces the display name. */
  public void changeDisplayName(String displayName) {
    requireActive();
    this.displayName = Objects.requireNonNull(displayName, "displayName");
  }

  /** Replaces the IANA time zone. */
  public void changeTimezone(String timezone) {
    requireActive();
    this.timezone = Objects.requireNonNull(timezone, "timezone");
  }

  /** Replaces the encoded password. */
  public void changePasswordHash(String passwordHash) {
    requireActive();
    this.passwordHash = Objects.requireNonNull(passwordHash, "passwordHash");
  }

  /**
   * Withdraws the account: clears the email and the password, replaces the display name with {@link
   * #WITHDRAWN_DISPLAY_NAME} and records the {@code WITHDRAWN} status. The row stays so that
   * references to the user remain valid; the email can sign up again as a new user.
   *
   * @param now time of the withdrawal
   */
  public void withdraw(Instant now) {
    requireActive();
    this.email = null;
    this.passwordHash = null;
    this.displayName = WITHDRAWN_DISPLAY_NAME;
    this.accountStatus = AccountStatus.WITHDRAWN;
    this.statusChangedAt = Objects.requireNonNull(now, "now");
  }

  private void requireActive() {
    if (!isActive()) {
      throw new IllegalStateException("Account " + getId() + " is not active");
    }
  }
}
