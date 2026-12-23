package com.thewings.orci.org;

import com.thewings.orci.common.id.Ids;
import com.thewings.orci.common.id.UuidEntity;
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
 * Orchestra or part group, arranged as a tree.
 *
 * <p>A group without a parent is the top of a tree (the orchestra). {@code rootGroupId} is the
 * denormalized top of the tree; the top group points to itself. Groups are never re-parented.
 *
 * <p>The {@link GroupKind} is fixed at creation. Only a top group may be {@code PERSONAL}; it has
 * no members besides its LEADER and no sub-groups.
 */
@Entity
@Table(name = "part_group")
@AttributeOverride(name = "id", column = @Column(name = "group_id"))
public class PartGroup extends UuidEntity {

  @Column(name = "parent_group_id")
  private UUID parentGroupId;

  @Column(name = "root_group_id", nullable = false)
  private UUID rootGroupId;

  @Column(name = "name", nullable = false)
  private String name;

  @Enumerated(EnumType.STRING)
  @Column(name = "kind", nullable = false, updatable = false)
  private GroupKind kind;

  @Enumerated(EnumType.STRING)
  @Column(name = "group_status", nullable = false)
  private GroupStatus groupStatus;

  @Column(name = "status_changed_at", nullable = false)
  private Instant statusChangedAt;

  /** For JPA. */
  protected PartGroup() {}

  /**
   * Creates the top group of a new tree.
   *
   * @param name group name
   * @param kind kind of the group, which never changes
   * @param now creation time, recorded as the start of the {@code ACTIVE} status
   */
  public PartGroup(String name, GroupKind kind, Instant now) {
    super(Ids.next());
    this.parentGroupId = null;
    this.rootGroupId = getId();
    init(name, kind, now);
  }

  /**
   * Creates a direct sub-group of {@code parent} in the same tree, always an {@code ENSEMBLE}.
   *
   * @param parent the parent group
   * @param name group name
   * @param now creation time, recorded as the start of the {@code ACTIVE} status
   */
  public PartGroup(PartGroup parent, String name, Instant now) {
    super(Ids.next());
    this.parentGroupId = parent.getId();
    this.rootGroupId = parent.getRootGroupId();
    init(name, GroupKind.ENSEMBLE, now);
  }

  private void init(String name, GroupKind kind, Instant now) {
    this.name = Objects.requireNonNull(name, "name");
    this.kind = Objects.requireNonNull(kind, "kind");
    this.groupStatus = GroupStatus.ACTIVE;
    this.statusChangedAt = Objects.requireNonNull(now, "now");
  }

  public UUID getParentGroupId() {
    return parentGroupId;
  }

  public UUID getRootGroupId() {
    return rootGroupId;
  }

  public String getName() {
    return name;
  }

  public GroupKind getKind() {
    return kind;
  }

  public GroupStatus getGroupStatus() {
    return groupStatus;
  }

  public Instant getStatusChangedAt() {
    return statusChangedAt;
  }

  /** Reports whether the group is {@code ACTIVE}. */
  public boolean isActive() {
    return groupStatus == GroupStatus.ACTIVE;
  }

  /** Replaces the name. */
  public void rename(String name) {
    requireActive();
    this.name = Objects.requireNonNull(name, "name");
  }

  /**
   * Discards the group ({@code deleteGroup}): records the {@code DISCARDED} status. The row stays
   * for the retention period; discarded groups are outside every view and management scope.
   *
   * @param now time of the deletion
   */
  public void discard(Instant now) {
    requireActive();
    this.groupStatus = GroupStatus.DISCARDED;
    this.statusChangedAt = Objects.requireNonNull(now, "now");
  }

  private void requireActive() {
    if (!isActive()) {
      throw new IllegalStateException("Group " + getId() + " is not active");
    }
  }
}
