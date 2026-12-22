package com.thewings.orchi.org;

import com.thewings.orchi.common.id.Ids;
import com.thewings.orchi.common.id.UuidEntity;
import jakarta.persistence.AttributeOverride;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Membership of a user in a group, with the user's role there.
 *
 * <p>The database allows one {@code ACTIVE} membership per user and tree ({@code rootGroupId}) and
 * one {@code ACTIVE} {@code LEADER} per group. Leaving keeps the row as {@code WITHDRAWN}; joining
 * again always creates a new row.
 */
@Entity
@Table(name = "membership")
@AttributeOverride(name = "id", column = @Column(name = "membership_id"))
public class Membership extends UuidEntity {

  @Column(name = "user_id", nullable = false)
  private UUID userId;

  @Column(name = "group_id", nullable = false)
  private UUID groupId;

  @Column(name = "root_group_id", nullable = false)
  private UUID rootGroupId;

  @Enumerated(EnumType.STRING)
  @Column(name = "role", nullable = false)
  private MembershipRole role;

  @Enumerated(EnumType.STRING)
  @Column(name = "membership_status", nullable = false)
  private MembershipStatus membershipStatus;

  @Column(name = "status_changed_at", nullable = false)
  private Instant statusChangedAt;

  /** For JPA. */
  protected Membership() {}

  /**
   * Creates an active membership.
   *
   * @param userId the member
   * @param groupId the group joined
   * @param rootGroupId top group of that group's tree
   * @param role role in the group
   * @param now creation time, recorded as the start of the {@code ACTIVE} status
   */
  public Membership(UUID userId, UUID groupId, UUID rootGroupId, MembershipRole role, Instant now) {
    super(Ids.next());
    this.userId = Objects.requireNonNull(userId, "userId");
    this.groupId = Objects.requireNonNull(groupId, "groupId");
    this.rootGroupId = Objects.requireNonNull(rootGroupId, "rootGroupId");
    this.role = Objects.requireNonNull(role, "role");
    this.membershipStatus = MembershipStatus.ACTIVE;
    this.statusChangedAt = Objects.requireNonNull(now, "now");
  }

  public UUID getUserId() {
    return userId;
  }

  public UUID getGroupId() {
    return groupId;
  }

  public UUID getRootGroupId() {
    return rootGroupId;
  }

  public MembershipRole getRole() {
    return role;
  }

  public MembershipStatus getMembershipStatus() {
    return membershipStatus;
  }

  public Instant getStatusChangedAt() {
    return statusChangedAt;
  }

  /** Reports whether the membership is {@code ACTIVE}. */
  public boolean isActive() {
    return membershipStatus == MembershipStatus.ACTIVE;
  }

  /** Reports whether the role is {@code LEADER}. */
  public boolean isLeader() {
    return role == MembershipRole.LEADER;
  }

  /**
   * Moves the membership to another group of the same tree; only {@code groupId} changes.
   *
   * @param group the new group
   * @throws IllegalArgumentException if the group belongs to another tree
   */
  public void moveTo(PartGroup group) {
    requireActive();
    if (!group.getRootGroupId().equals(rootGroupId)) {
      throw new IllegalArgumentException(
          "Group " + group.getId() + " is not in the tree " + rootGroupId);
    }
    this.groupId = group.getId();
  }

  /** Replaces the role in the group. */
  public void changeRole(MembershipRole role) {
    requireActive();
    this.role = Objects.requireNonNull(role, "role");
  }

  /**
   * Ends the membership ({@code leave}, {@code removeMember}, {@code deleteGroup} or account
   * withdrawal): records the {@code WITHDRAWN} status. The row stays for the retention period.
   *
   * @param now time of the withdrawal
   */
  public void withdraw(Instant now) {
    requireActive();
    this.membershipStatus = MembershipStatus.WITHDRAWN;
    this.statusChangedAt = Objects.requireNonNull(now, "now");
  }

  private void requireActive() {
    if (!isActive()) {
      throw new IllegalStateException("Membership " + getId() + " is not active");
    }
  }
}
