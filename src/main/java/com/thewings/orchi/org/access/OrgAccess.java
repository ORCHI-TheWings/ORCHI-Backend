package com.thewings.orchi.org.access;

import com.thewings.orchi.account.spi.LeaderDirectory;
import com.thewings.orchi.common.error.DomainException;
import com.thewings.orchi.common.error.HttpProblem;
import com.thewings.orchi.org.GroupStatus;
import com.thewings.orchi.org.Membership;
import com.thewings.orchi.org.MembershipRepository;
import com.thewings.orchi.org.MembershipRole;
import com.thewings.orchi.org.MembershipStatus;
import com.thewings.orchi.org.PartGroup;
import com.thewings.orchi.org.PartGroupRepository;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Organisation permission predicates of the specification (§1.4).
 *
 * <ul>
 *   <li>{@code ANY_LEADER}: {@link #isAnyLeader}, also the {@link LeaderDirectory} of the account
 *       package.
 *   <li>{@code MANAGER(g)}: {@link #canManage} — {@code g} is in the subtree (itself included) of a
 *       group where the user is LEADER.
 *   <li>{@code VIEWER(g)}: {@link #canView} — {@code g} is the user's group or one of its
 *       ancestors, or {@code MANAGER(g)}.
 * </ul>
 *
 * <p>Only {@code ACTIVE} memberships count, and a {@code DISCARDED} group is neither viewable nor
 * manageable. A user has at most one active membership per tree, so the predicates look at that
 * membership only. Services call {@link #requireVisible} ({@code 404}) before {@link
 * #requireManager} ({@code 403}), so a target outside the caller's view never reveals that it
 * exists.
 */
@Component
@Transactional(readOnly = true)
public class OrgAccess implements LeaderDirectory {

  private final PartGroupRepository groups;
  private final MembershipRepository memberships;

  OrgAccess(PartGroupRepository groups, MembershipRepository memberships) {
    this.groups = groups;
    this.memberships = memberships;
  }

  /** What a user may do with a group. */
  private enum Relation {
    NONE,
    VIEWER,
    MANAGER
  }

  /** The target group and the user's relation to it. */
  private record Access(PartGroup group, Relation relation) {

    private static final Access NONE = new Access(null, Relation.NONE);
  }

  /** Reports whether the user has at least one active {@code LEADER} membership. */
  @Override
  public boolean isAnyLeader(UUID userId) {
    return memberships.existsByUserIdAndRoleAndMembershipStatus(
        userId, MembershipRole.LEADER, MembershipStatus.ACTIVE);
  }

  /** Reports whether the user may manage the group ({@code MANAGER(g)}). */
  public boolean canManage(UUID userId, UUID groupId) {
    return access(userId, groupId).relation() == Relation.MANAGER;
  }

  /** Reports whether the user may see the group ({@code VIEWER(g)}). */
  public boolean canView(UUID userId, UUID groupId) {
    return access(userId, groupId).relation() != Relation.NONE;
  }

  /**
   * Returns every group the user may see: for each active membership its group and the ancestors of
   * that group, and for a LEADER membership also every active group below it.
   */
  public Set<UUID> viewableGroupIds(UUID userId) {
    Set<UUID> viewable = new HashSet<>();
    for (Membership membership :
        memberships.findByUserIdAndMembershipStatusOrderByIdAsc(userId, MembershipStatus.ACTIVE)) {
      GroupTree tree = activeTree(membership.getRootGroupId());
      viewable.addAll(tree.ancestorsOrSelf(membership.getGroupId()));
      if (membership.isLeader()) {
        viewable.addAll(tree.descendantsOrSelf(membership.getGroupId()));
      }
    }
    return viewable;
  }

  /**
   * Returns the group if the user may see it.
   *
   * @throws DomainException {@code 404} when the group does not exist, is discarded or is outside
   *     the user's view
   */
  public PartGroup requireVisible(UUID userId, UUID groupId) {
    Access access = access(userId, groupId);
    if (access.relation() == Relation.NONE) {
      throw new DomainException(HttpProblem.NOT_FOUND);
    }
    return access.group();
  }

  /**
   * Returns the group if the user may manage it.
   *
   * @throws DomainException {@code 404} as {@link #requireVisible}, then {@code 403} when the user
   *     sees the group but may not manage it
   */
  public PartGroup requireManager(UUID userId, UUID groupId) {
    Access access = access(userId, groupId);
    if (access.relation() == Relation.NONE) {
      throw new DomainException(HttpProblem.NOT_FOUND);
    }
    if (access.relation() != Relation.MANAGER) {
      throw new DomainException(HttpProblem.FORBIDDEN);
    }
    return access.group();
  }

  private Access access(UUID userId, UUID groupId) {
    Optional<UUID> rootGroupId = groups.findRootGroupIdById(groupId);
    if (rootGroupId.isEmpty()) {
      return Access.NONE;
    }
    Optional<Membership> own =
        memberships.findByUserIdAndRootGroupIdAndMembershipStatus(
            userId, rootGroupId.get(), MembershipStatus.ACTIVE);
    if (own.isEmpty()) {
      return Access.NONE;
    }
    GroupTree tree = activeTree(rootGroupId.get());
    PartGroup group = tree.get(groupId);
    if (group == null) {
      return Access.NONE;
    }
    UUID ownGroupId = own.get().getGroupId();
    if (own.get().isLeader() && tree.isAncestorOrSelf(ownGroupId, groupId)) {
      return new Access(group, Relation.MANAGER);
    }
    if (tree.isAncestorOrSelf(groupId, ownGroupId)) {
      return new Access(group, Relation.VIEWER);
    }
    return Access.NONE;
  }

  private GroupTree activeTree(UUID rootGroupId) {
    return new GroupTree(groups.findByRootGroupIdAndGroupStatus(rootGroupId, GroupStatus.ACTIVE));
  }
}
