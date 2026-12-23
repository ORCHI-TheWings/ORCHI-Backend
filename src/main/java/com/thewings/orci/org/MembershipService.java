package com.thewings.orci.org;

import com.thewings.orci.account.User;
import com.thewings.orci.account.UserRepository;
import com.thewings.orci.common.error.ApiErrorCode;
import com.thewings.orci.common.error.DomainException;
import com.thewings.orci.common.error.HttpProblem;
import com.thewings.orci.common.page.PageParams;
import com.thewings.orci.org.access.OrgAccess;
import java.time.Clock;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Membership operations ({@code /memberships} and the membership lists).
 *
 * <p>A membership is visible to its own user and to everyone who may see its group ({@code SELF ∨
 * VIEWER(group)}); a membership outside that view is {@code 404}. Lists show {@code ACTIVE}
 * memberships only, oldest first. Every change locks the root group of the tree first ({@link
 * OrgLock}) and reads the membership after the lock.
 */
@Service
public class MembershipService {

  private static final Sort OLDEST_FIRST = Sort.by(Sort.Order.asc("id"));

  private final MembershipRepository memberships;
  private final PartGroupRepository groups;
  private final UserRepository users;
  private final OrgAccess access;
  private final OrgLock lock;
  private final Clock clock;

  MembershipService(
      MembershipRepository memberships,
      PartGroupRepository groups,
      UserRepository users,
      OrgAccess access,
      OrgLock lock,
      Clock clock) {
    this.memberships = memberships;
    this.groups = groups;
    this.users = users;
    this.access = access;
    this.lock = lock;
    this.clock = clock;
  }

  /** Returns a page of the active members of the group ({@code VIEWER(g)}). */
  @Transactional(readOnly = true)
  public MembershipPage listGroupMemberships(UUID callerId, UUID groupId, PageParams paging) {
    access.requireVisible(callerId, groupId);
    return MembershipPage.of(
        memberships.findByGroupIdAndMembershipStatus(
            groupId, MembershipStatus.ACTIVE, paging.toPageable(OLDEST_FIRST)));
  }

  /**
   * Returns a page of the caller's own active memberships ({@code SELF}).
   *
   * @throws DomainException {@code 404} when no user has this ID, {@code 403} for another user
   */
  @Transactional(readOnly = true)
  public MembershipPage listUserMemberships(UUID callerId, UUID userId, PageParams paging) {
    if (!userId.equals(callerId)) {
      throw new DomainException(
          users.existsById(userId) ? HttpProblem.FORBIDDEN : HttpProblem.NOT_FOUND);
    }
    return MembershipPage.of(
        memberships.findByUserIdAndMembershipStatus(
            userId, MembershipStatus.ACTIVE, paging.toPageable(OLDEST_FIRST)));
  }

  /**
   * Adds an active user to the group as a {@code MEMBER} ({@code MANAGER(g)}, {@code
   * addMember(user)}).
   *
   * @throws DomainException {@code 409 PERSONAL_GROUP} when the group is a personal group; {@code
   *     400 INVALID_REFERENCE} when {@code userId} is not an active user; {@code 409
   *     ALREADY_MEMBER} when the user already has an active membership in the tree
   */
  @Transactional
  public MembershipResponse createMembership(
      UUID callerId, UUID groupId, MembershipCreateRequest request) {
    // User row before root group: a concurrent withdrawal of the user sees the new membership.
    Optional<User> user = users.findByIdForShare(request.userId());
    PartGroup group = lock.acquireTreeOf(groupId);
    access.requireManager(callerId, groupId);
    if (group.getKind() == GroupKind.PERSONAL) {
      throw new DomainException(ApiErrorCode.PERSONAL_GROUP);
    }
    UUID userId =
        user.filter(User::isActive)
            .map(User::getId)
            .orElseThrow(() -> new DomainException(ApiErrorCode.INVALID_REFERENCE));
    if (memberships
        .findByUserIdAndRootGroupIdAndMembershipStatus(
            userId, group.getRootGroupId(), MembershipStatus.ACTIVE)
        .isPresent()) {
      throw new DomainException(ApiErrorCode.ALREADY_MEMBER);
    }
    Membership membership =
        memberships.save(
            new Membership(
                userId, groupId, group.getRootGroupId(), MembershipRole.MEMBER, clock.instant()));
    return MembershipResponse.of(membership);
  }

  /** Returns the membership ({@code SELF ∨ VIEWER(group)}). */
  @Transactional(readOnly = true)
  public MembershipResponse getMembership(UUID callerId, UUID membershipId) {
    Membership membership =
        memberships
            .findById(membershipId)
            .orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
    requireVisible(callerId, membership);
    return MembershipResponse.of(membership);
  }

  /**
   * Ends the caller's own membership ({@code SELF}, {@code leave()}). Leaving a membership that has
   * already ended returns it unchanged.
   *
   * @throws DomainException {@code 409 LEADER_SUCCESSOR_REQUIRED} or {@code 409 USE_DELETE_GROUP}
   *     for a LEADER, see {@link #requireLeavable}
   */
  @Transactional
  public MembershipResponse leaveMembership(UUID callerId, UUID membershipId) {
    Membership membership = lockAndGet(membershipId);
    requireVisible(callerId, membership);
    if (!membership.getUserId().equals(callerId)) {
      throw new DomainException(HttpProblem.FORBIDDEN);
    }
    if (membership.isActive()) {
      requireLeavable(membership);
      membership.withdraw(clock.instant());
    }
    return MembershipResponse.of(membership);
  }

  /**
   * Ends another user's membership ({@code MANAGER(group)}, {@code removeMember(membership)}).
   * Removing a membership that has already ended returns it unchanged.
   *
   * @throws DomainException {@code 409 LEADER_SUCCESSOR_REQUIRED} when the membership is a LEADER
   */
  @Transactional
  public MembershipResponse removeMembership(UUID callerId, UUID membershipId) {
    Membership membership = lockAndGet(membershipId);
    requireVisible(callerId, membership);
    requireManager(callerId, membership.getGroupId());
    if (membership.isActive()) {
      if (membership.isLeader()) {
        throw new DomainException(ApiErrorCode.LEADER_SUCCESSOR_REQUIRED);
      }
      membership.withdraw(clock.instant());
    }
    return MembershipResponse.of(membership);
  }

  /**
   * Moves an active membership to another group of the same tree ({@code MANAGER(source) ∧
   * MANAGER(target)}, {@code moveMember(membership, target)}). Only {@code groupId} changes.
   *
   * @throws DomainException {@code 404} when the membership has ended; {@code 400
   *     INVALID_REFERENCE} when the target is not an active group of the same tree; {@code 409
   *     LEADER_SUCCESSOR_REQUIRED} when the membership is a LEADER
   */
  @Transactional
  public MembershipResponse moveMembership(
      UUID callerId, UUID membershipId, MembershipMoveRequest request) {
    Membership membership = lockAndGet(membershipId);
    requireVisible(callerId, membership);
    if (!membership.isActive()) {
      throw new DomainException(HttpProblem.NOT_FOUND);
    }
    requireManager(callerId, membership.getGroupId());
    PartGroup target =
        groups
            .findById(request.targetGroupId())
            .filter(
                group ->
                    group.isActive() && group.getRootGroupId().equals(membership.getRootGroupId()))
            .orElseThrow(() -> new DomainException(ApiErrorCode.INVALID_REFERENCE));
    requireManager(callerId, target.getId());
    if (membership.isLeader()) {
      throw new DomainException(ApiErrorCode.LEADER_SUCCESSOR_REQUIRED);
    }
    membership.moveTo(target);
    return MembershipResponse.of(membership);
  }

  /**
   * Rejects ending an active LEADER membership by leaving or by account withdrawal: a group needs a
   * LEADER, so the LEADER of a group with other members or sub-groups must hand over the role first
   * ({@code assignLeader}), and the only member of a group without sub-groups must delete the group
   * instead ({@code deleteGroup}). Callers hold the lock of the membership's tree.
   *
   * @throws DomainException {@code 409 LEADER_SUCCESSOR_REQUIRED} or {@code 409 USE_DELETE_GROUP}
   */
  void requireLeavable(Membership membership) {
    if (!membership.isLeader()) {
      return;
    }
    UUID groupId = membership.getGroupId();
    boolean alone =
        memberships.countByGroupIdAndMembershipStatus(groupId, MembershipStatus.ACTIVE) == 1
            && !groups.existsByParentGroupIdAndGroupStatus(groupId, GroupStatus.ACTIVE);
    throw new DomainException(
        alone ? ApiErrorCode.USE_DELETE_GROUP : ApiErrorCode.LEADER_SUCCESSOR_REQUIRED);
  }

  /** Locks the tree of the membership and returns the membership, read after the lock. */
  private Membership lockAndGet(UUID membershipId) {
    UUID rootGroupId =
        memberships
            .findRootGroupIdById(membershipId)
            .orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
    lock.acquire(rootGroupId);
    return memberships.findById(membershipId).orElseThrow();
  }

  /** Throws {@code 404} unless the membership is the caller's own or its group is visible. */
  private void requireVisible(UUID callerId, Membership membership) {
    if (!membership.getUserId().equals(callerId)
        && !access.canView(callerId, membership.getGroupId())) {
      throw new DomainException(HttpProblem.NOT_FOUND);
    }
  }

  /** Throws {@code 403} unless the caller may manage the group. */
  private void requireManager(UUID callerId, UUID groupId) {
    if (!access.canManage(callerId, groupId)) {
      throw new DomainException(HttpProblem.FORBIDDEN);
    }
  }
}
