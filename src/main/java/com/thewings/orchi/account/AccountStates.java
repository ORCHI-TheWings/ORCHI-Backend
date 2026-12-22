package com.thewings.orchi.account;

import com.thewings.orchi.security.AccountStateLookup;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Account states for the security layer, read from the user row on every request. */
@Component
class AccountStates implements AccountStateLookup {

  private final UserRepository users;

  AccountStates(UserRepository users) {
    this.users = users;
  }

  @Override
  public AccountState stateOf(UUID userId) {
    return users
        .findAccountStatusById(userId)
        .map(status -> status == AccountStatus.ACTIVE ? AccountState.ACTIVE : AccountState.INACTIVE)
        .orElse(AccountState.UNKNOWN);
  }
}
