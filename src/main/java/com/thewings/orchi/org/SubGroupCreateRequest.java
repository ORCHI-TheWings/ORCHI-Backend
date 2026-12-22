package com.thewings.orchi.org;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

/**
 * Body of {@code POST /part-groups/{groupId}/part-groups} ({@code createSubGroup(name, leader)}).
 *
 * @param name group name
 * @param leaderUserId the user who becomes LEADER of the new group; a member of the same tree is
 *     moved into it
 */
public record SubGroupCreateRequest(@NotBlank String name, @NotNull UUID leaderUserId) {}
