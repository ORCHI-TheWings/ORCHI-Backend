package com.thewings.orchi.account.spi;

import java.util.UUID;

/**
 * Answers the {@code ANY_LEADER} permission of the account operations.
 *
 * <p>Implemented by the {@code org} package. The account package receives it through an {@code
 * ObjectProvider}; while no implementation exists, nobody is a LEADER.
 */
public interface LeaderDirectory {

  /** Reports whether {@code userId} has at least one active {@code LEADER} membership. */
  boolean isAnyLeader(UUID userId);
}
