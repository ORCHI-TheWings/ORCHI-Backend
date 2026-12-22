package com.thewings.orchi.org;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

/**
 * Groups.
 *
 * <p>Every change of an organisation tree first locks its root group with {@link
 * #findByIdForUpdate} (through {@link OrgLock}), so changes of one tree never overlap.
 */
public interface PartGroupRepository extends JpaRepository<PartGroup, UUID> {

  /** Returns the group, locked exclusively until commit. */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select g from PartGroup g where g.id = :groupId")
  Optional<PartGroup> findByIdForUpdate(UUID groupId);

  /** Returns the root of the tree of {@code groupId}, or empty when no group has this ID. */
  @Query("select g.rootGroupId from PartGroup g where g.id = :groupId")
  Optional<UUID> findRootGroupIdById(UUID groupId);

  /** Returns the groups of one tree that have the status. */
  List<PartGroup> findByRootGroupIdAndGroupStatus(UUID rootGroupId, GroupStatus groupStatus);

  /** Returns the direct sub-groups of {@code parentGroupId} that have the status, oldest first. */
  List<PartGroup> findByParentGroupIdAndGroupStatusOrderByIdAsc(
      UUID parentGroupId, GroupStatus groupStatus);

  /** Reports whether {@code parentGroupId} has a direct sub-group with the status. */
  boolean existsByParentGroupIdAndGroupStatus(UUID parentGroupId, GroupStatus groupStatus);
}
