package com.thewings.orchi.account.spi;

import java.time.Instant;
import java.util.UUID;

/**
 * Takes part in an account withdrawal, inside its transaction.
 *
 * <p>Implemented by the packages that keep data of the user, such as {@code org} for memberships.
 * The account package calls every implementation (none is required): first {@link #check} on all of
 * them, then, after the account row is withdrawn, {@link #onWithdrawn} on all of them.
 */
public interface WithdrawalHook {

  /**
   * Rejects the withdrawal by throwing a {@code DomainException}, for example {@code 409
   * LEADER_SUCCESSOR_REQUIRED}; returns normally to allow it.
   */
  void check(UUID userId);

  /** Records the consequences of the withdrawal of {@code userId} at {@code at}. */
  void onWithdrawn(UUID userId, Instant at);
}
