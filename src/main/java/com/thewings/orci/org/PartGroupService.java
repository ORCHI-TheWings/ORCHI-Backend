package com.thewings.orci.org;

import com.thewings.orci.account.User;
import com.thewings.orci.account.UserRepository;
import com.thewings.orci.common.error.ApiErrorCode;
import com.thewings.orci.common.error.DomainException;
import com.thewings.orci.common.error.HttpProblem;
import com.thewings.orci.org.access.OrgAccess;
import com.thewings.orci.org.spi.GroupLifecycleHook;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Group operations ({@code /part-groups}).
 *
 * <p>Every change of an existing tree locks its root group first ({@link OrgLock}) and checks the
 * caller's permission after the lock: {@code 404} when the group is outside the caller's view, then
 * {@code 403} when the caller may see but not manage it.
 */
@Service
public class PartGroupService {

  private final PartGroupRepository groups;
  private final MembershipRepository memberships;
  private final UserRepository users;
  private final OrgAccess access;
  private final OrgLock lock;
  private final Clock clock;
  private final ObjectProvider<GroupLifecycleHook> hooks;

  PartGroupService(
      PartGroupRepository groups,
      MembershipRepository memberships,
      UserRepository users,
      OrgAccess access,
      OrgLock lock,
      Clock clock,
      ObjectProvider<GroupLifecycleHook> hooks) {
    this.groups = groups;
    this.memberships = memberships;
    this.users = users;
    this.access = access;
    this.lock = lock;
    this.clock = clock;
    this.hooks = hooks;
  }

  /**
   * Creates an orchestra, the top group of a new tree, with the caller as its LEADER ({@code
   * AUTHENTICATED}).
   *
   * @throws DomainException {@code 401 ACCOUNT_WITHDRAWN} when the caller withdrew concurrently
   */
  @Transactional
  public PartGroupResponse createPartGroup(UUID callerId, PartGroupCreateRequest request) {
    // Locked shared like every other new membership of a user, so a concurrent withdrawal of the
    // caller either sees this membership or is seen by this check.
    users
        .findByIdForShare(callerId)
        .filter(User::isActive)
        .orElseThrow(() -> new DomainException(ApiErrorCode.ACCOUNT_WITHDRAWN));
    Instant now = clock.instant();
    PartGroup group = groups.save(new PartGroup(request.name(), request.kind(), now));
    memberships.save(
        new Membership(callerId, group.getId(), group.getId(), MembershipRole.LEADER, now));
    return PartGroupResponse.of(group);
  }

  /** Returns the group ({@code VIEWER(g)}). */
  @Transactional(readOnly = true)
  public PartGroupResponse getPartGroup(UUID callerId, UUID groupId) {
    return PartGroupResponse.of(access.requireVisible(callerId, groupId));
  }

  /** Returns the active direct sub-groups of the group, oldest first ({@code VIEWER(g)}). */
  @Transactional(readOnly = true)
  public List<PartGroupResponse> listSubGroups(UUID callerId, UUID groupId) {
    access.requireVisible(callerId, groupId);
    return groups
        .findByParentGroupIdAndGroupStatusOrderByIdAsc(groupId, GroupStatus.ACTIVE)
        .stream()
        .map(PartGroupResponse::of)
        .toList();
  }

  /**
   * Creates a direct sub-group with a LEADER ({@code MANAGER(g)}, {@code createSubGroup(name,
   * leader)}).
   *
   * <p>A leader who is already a {@code MEMBER} of the same tree is moved into the new group as its
   * LEADER, keeping the membership; that needs {@code MANAGER} of the leader's current group too.
   * Any other active user gets a new LEADER membership.
   *
   * @throws DomainException {@code 409 PERSONAL_GROUP} when the parent is a personal group; {@code
   *     403} when the caller may not manage the leader's current group; {@code 400
   *     INVALID_REFERENCE} when {@code leaderUserId} is not an active user; {@code 409
   *     LEADER_SUCCESSOR_REQUIRED} when the leader is LEADER of another group of the tree
   */
  @Transactional
  public PartGroupResponse createSubGroup(
      UUID callerId, UUID parentGroupId, SubGroupCreateRequest request) {
    Optional<User> leaderUser = users.findByIdForShare(request.leaderUserId());
    PartGroup parent = lock.acquireTreeOf(parentGroupId);
    access.requireManager(callerId, parentGroupId);
    if (parent.getKind() == GroupKind.PERSONAL) {
      throw new DomainException(ApiErrorCode.PERSONAL_GROUP);
    }
    UUID leaderId =
        leaderUser
            .filter(User::isActive)
            .map(User::getId)
            .orElseThrow(() -> new DomainException(ApiErrorCode.INVALID_REFERENCE));
    Optional<Membership> existing =
        memberships.findByUserIdAndRootGroupIdAndMembershipStatus(
            leaderId, parent.getRootGroupId(), MembershipStatus.ACTIVE);
    if (existing.isPresent()) {
      if (existing.get().isLeader()) {
        throw new DomainException(ApiErrorCode.LEADER_SUCCESSOR_REQUIRED);
      }
      if (!access.canManage(callerId, existing.get().getGroupId())) {
        throw new DomainException(HttpProblem.FORBIDDEN);
      }
    }
    Instant now = clock.instant();
    PartGroup group = groups.save(new PartGroup(parent, request.name(), now));
    if (existing.isPresent()) {
      // Inserting the group is flushed before this update of the membership.
      existing.get().moveTo(group);
      existing.get().changeRole(MembershipRole.LEADER);
    } else {
      memberships.save(
          new Membership(
              leaderId, group.getId(), group.getRootGroupId(), MembershipRole.LEADER, now));
    }
    return PartGroupResponse.of(group);
  }

  /** Renames the group ({@code MANAGER(g)}); an absent name leaves it unchanged. */
  @Transactional
  public PartGroupResponse updatePartGroup(
      UUID callerId, UUID groupId, PartGroupUpdateRequest request) {
    lock.acquireTreeOf(groupId);
    PartGroup group = access.requireManager(callerId, groupId);
    if (request.name() != null) {
      group.rename(request.name());
    }
    return PartGroupResponse.of(group);
  }

  /**
   * Hands the LEADER role of the group to one of its active members; the previous LEADER becomes a
   * {@code MEMBER} ({@code MANAGER(g)}, {@code assignLeader(membership)}). Assigning the current
   * LEADER changes nothing.
   *
   * @throws DomainException {@code 400 INVALID_REFERENCE} when {@code membershipId} is not an
   *     active membership of the group; whatever a {@link GroupLifecycleHook} rejects, such as
   *     {@code 409 LEADER_HAS_OPEN_DRAFT}
   */
  @Transactional
  public PartGroupResponse assignLeader(UUID callerId, UUID groupId, AssignLeaderRequest request) {
    lock.acquireTreeOf(groupId);
    PartGroup group = access.requireManager(callerId, groupId);
    Membership successor =
        memberships
            .findById(request.membershipId())
            .filter(membership -> membership.isActive() && membership.getGroupId().equals(groupId))
            .orElseThrow(() -> new DomainException(ApiErrorCode.INVALID_REFERENCE));
    if (successor.isLeader()) {
      return PartGroupResponse.of(group);
    }
    Membership leader =
        memberships
            .findByGroupIdAndRoleAndMembershipStatus(
                groupId, MembershipRole.LEADER, MembershipStatus.ACTIVE)
            .orElseThrow();
    hooks.orderedStream().forEach(hook -> hook.checkAssignLeader(groupId, leader.getUserId()));
    leader.changeRole(MembershipRole.MEMBER);
    // The group may have one active LEADER at a time (unique index): demote first.
    memberships.flush();
    successor.changeRole(MembershipRole.LEADER);
    return PartGroupResponse.of(group);
  }

  /**
   * Discards a group without sub-groups whose only member is its LEADER, and ends that membership
   * ({@code MANAGER(g)}, {@code deleteGroup()}).
   *
   * @throws DomainException {@code 409 GROUP_HAS_SUBGROUPS} when the group has an active sub-group;
   *     {@code 409 GROUP_HAS_OTHER_MEMBERS} when it has two or more active members; whatever a
   *     {@link GroupLifecycleHook} rejects, such as {@code 409 FOREIGN_DRAFT_OPEN}
   */
  @Transactional
  public PartGroupResponse deleteGroup(UUID callerId, UUID groupId) {
    lock.acquireTreeOf(groupId);
    PartGroup group = access.requireManager(callerId, groupId);
    List<Membership> members = requireDeletable(callerId, groupId);
    Instant now = clock.instant();
    group.discard(now);
    members.forEach(member -> member.withdraw(now));
    groups.flush();
    hooks.orderedStream().forEach(hook -> hook.onGroupDiscarded(groupId, now));
    return PartGroupResponse.of(group);
  }

  /** Checks the preconditions of {@code deleteGroup} and returns the group's active members. */
  private List<Membership> requireDeletable(UUID callerId, UUID groupId) {
    if (groups.existsByParentGroupIdAndGroupStatus(groupId, GroupStatus.ACTIVE)) {
      throw new DomainException(ApiErrorCode.GROUP_HAS_SUBGROUPS);
    }
    List<Membership> members =
        memberships.findByGroupIdAndMembershipStatus(groupId, MembershipStatus.ACTIVE);
    if (members.size() > 1) {
      throw new DomainException(ApiErrorCode.GROUP_HAS_OTHER_MEMBERS);
    }
    hooks.orderedStream().forEach(hook -> hook.checkDeleteGroup(groupId, callerId));
    return members;
  }
}
