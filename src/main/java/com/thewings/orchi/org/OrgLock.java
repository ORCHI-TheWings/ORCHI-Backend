package com.thewings.orchi.org;

import com.thewings.orchi.common.error.DomainException;
import com.thewings.orchi.common.error.HttpProblem;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Serializes the changes of one organisation tree by locking its root {@link PartGroup} row.
 *
 * <p>Every organisation change (adding, moving, leaving or removing a member, assigning a LEADER,
 * creating a sub-group, renaming or deleting a group, withdrawing an account) locks the root group
 * with {@code SELECT ... FOR UPDATE} before it reads the state it checks, and reads that state only
 * after the lock. Locks are taken in the order user row → root group → score; an account withdrawal
 * that spans several trees locks their roots in ascending ID order.
 */
@Component
public class OrgLock {

  private final PartGroupRepository groups;

  OrgLock(PartGroupRepository groups) {
    this.groups = groups;
  }

  /**
   * Locks the root group of a tree until the transaction ends.
   *
   * @param rootGroupId the root group
   * @return the locked root group
   * @throws DomainException {@code 404} when no group has this ID
   */
  public PartGroup acquire(UUID rootGroupId) {
    return groups
        .findByIdForUpdate(rootGroupId)
        .orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
  }

  /**
   * Locks the tree of a group and returns the group, read after the lock.
   *
   * @param groupId any group of the tree
   * @return the group
   * @throws DomainException {@code 404} when no group has this ID
   */
  public PartGroup acquireTreeOf(UUID groupId) {
    UUID rootGroupId =
        groups
            .findRootGroupIdById(groupId)
            .orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
    acquire(rootGroupId);
    return groups.findById(groupId).orElseThrow();
  }
}
