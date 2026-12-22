package com.thewings.orchi.org;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/**
 * Memberships.
 *
 * <p>A user has at most one {@code ACTIVE} membership per tree and a group at most one {@code
 * ACTIVE} {@code LEADER} (unique indexes of the baseline migration).
 */
public interface MembershipRepository extends JpaRepository<Membership, UUID> {

  /** Returns the root group of the membership's tree, or empty when no membership has this ID. */
  @Query("select m.rootGroupId from Membership m where m.id = :membershipId")
  Optional<UUID> findRootGroupIdById(UUID membershipId);

  /** Returns the roots of the trees in which the user has a membership with the status. */
  @Query(
      "select distinct m.rootGroupId from Membership m"
          + " where m.userId = :userId and m.membershipStatus = :status")
  List<UUID> findRootGroupIdsOfUser(UUID userId, MembershipStatus status);

  /** Returns the user's membership with the status in one tree; at most one is {@code ACTIVE}. */
  Optional<Membership> findByUserIdAndRootGroupIdAndMembershipStatus(
      UUID userId, UUID rootGroupId, MembershipStatus membershipStatus);

  /** Returns the user's memberships with the status, oldest first. */
  List<Membership> findByUserIdAndMembershipStatusOrderByIdAsc(
      UUID userId, MembershipStatus membershipStatus);

  /** Returns a page of the user's memberships with the status. */
  Page<Membership> findByUserIdAndMembershipStatus(
      UUID userId, MembershipStatus membershipStatus, Pageable pageable);

  /** Returns the group's memberships with the status. */
  List<Membership> findByGroupIdAndMembershipStatus(
      UUID groupId, MembershipStatus membershipStatus);

  /** Returns a page of the group's memberships with the status. */
  Page<Membership> findByGroupIdAndMembershipStatus(
      UUID groupId, MembershipStatus membershipStatus, Pageable pageable);

  /** Counts the group's memberships with the status. */
  long countByGroupIdAndMembershipStatus(UUID groupId, MembershipStatus membershipStatus);

  /** Returns the group's membership with the role and status; one {@code ACTIVE LEADER} at most. */
  Optional<Membership> findByGroupIdAndRoleAndMembershipStatus(
      UUID groupId, MembershipRole role, MembershipStatus membershipStatus);

  /** Reports whether the user has a membership with the role and status. */
  boolean existsByUserIdAndRoleAndMembershipStatus(
      UUID userId, MembershipRole role, MembershipStatus membershipStatus);
}
