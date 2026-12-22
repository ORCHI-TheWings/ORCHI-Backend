package com.thewings.orchi.security;

import java.util.UUID;

/**
 * Tells the security layer whether the user of a valid access token may still use it.
 *
 * <p>Implemented by the {@code account} package, which the security package must not import.
 */
public interface AccountStateLookup {

  /** Account states that decide what a valid access token is worth. */
  enum AccountState {
    /** The account is active; the request is authenticated. */
    ACTIVE,
    /**
     * The account exists but is not active; a protected request is {@code 401 ACCOUNT_WITHDRAWN}.
     */
    INACTIVE,
    /** No user has this ID; the token is treated as invalid. */
    UNKNOWN
  }

  /** Returns the state of the account of {@code userId}. */
  AccountState stateOf(UUID userId);
}
