package com.thewings.orci.org;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

/**
 * Schema {@code PartGroup}: an orchestra (top group) or a part group.
 *
 * @param groupId the group
 * @param parentGroupId the parent group; {@code null} for the top group of a tree
 * @param rootGroupId the top group of the tree; the top group itself for a top group
 * @param name group name
 * @param kind {@code PERSONAL} or {@code ENSEMBLE}, fixed at creation
 * @param groupStatus {@code ACTIVE}, or {@code DISCARDED} after {@code deleteGroup}
 */
@Schema(name = "PartGroup")
public record PartGroupResponse(
    UUID groupId,
    UUID parentGroupId,
    UUID rootGroupId,
    String name,
    GroupKind kind,
    GroupStatus groupStatus) {

  /** Returns the response of {@code group}. */
  public static PartGroupResponse of(PartGroup group) {
    return new PartGroupResponse(
        group.getId(),
        group.getParentGroupId(),
        group.getRootGroupId(),
        group.getName(),
        group.getKind(),
        group.getGroupStatus());
  }
}
