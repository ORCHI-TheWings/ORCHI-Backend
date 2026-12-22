package com.thewings.orchi.score;

import com.thewings.orchi.org.PartGroup;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

/**
 * Schema {@code GroupRef}: the owning group of a score, {@code {groupId, name}}.
 *
 * @param groupId the group
 * @param name group name
 */
@Schema(name = "GroupRef")
public record GroupRefResponse(UUID groupId, String name) {

  /** Returns the reference to {@code group}. */
  public static GroupRefResponse of(PartGroup group) {
    return new GroupRefResponse(group.getId(), group.getName());
  }
}
