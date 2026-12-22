package com.thewings.orchi.org;

import jakarta.validation.constraints.NotNull;
import java.util.UUID;

/**
 * Body of {@code POST /part-groups/{groupId}/assign-leader}.
 *
 * @param membershipId the active membership of the group whose user becomes LEADER
 */
public record AssignLeaderRequest(@NotNull UUID membershipId) {}
