package com.thewings.orchi.org.spi;

import java.time.Instant;
import java.util.UUID;

/**
 * Takes part in the group operations {@code assignLeader} and {@code deleteGroup}, inside their
 * transaction and while the root group of the tree is locked.
 *
 * <p>Implemented by the packages that keep data of a group, such as {@code score} for drafts and
 * versions. The org package calls every implementation (none is required): the {@code check} method
 * on all of them first, then, after the change, the {@code on} method on all of them.
 */
public interface GroupLifecycleHook {

  /**
   * Rejects handing over the LEADER role of a group by throwing a {@code DomainException}, for
   * example {@code 409 LEADER_HAS_OPEN_DRAFT}; returns normally to allow it.
   *
   * @param groupId the group
   * @param currentLeaderUserId the user who is LEADER of the group until the hand-over
   */
  void checkAssignLeader(UUID groupId, UUID currentLeaderUserId);

  /**
   * Rejects deleting a group by throwing a {@code DomainException}, for example {@code 409
   * FOREIGN_DRAFT_OPEN}; returns normally to allow it.
   *
   * @param groupId the group
   * @param callerUserId the user who deletes it
   */
  void checkDeleteGroup(UUID groupId, UUID callerUserId);

  /**
   * Records the consequences of discarding {@code groupId} at {@code at}, for example discarding
   * the versions of its scores.
   */
  void onGroupDiscarded(UUID groupId, Instant at);
}
