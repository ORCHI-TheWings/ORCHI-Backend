package com.thewings.orchi.org;

import jakarta.validation.constraints.NotNull;
import java.util.UUID;

/**
 * Body of {@code POST /part-groups/{groupId}/memberships} ({@code addMember(user)}).
 *
 * @param userId the active user who becomes a {@code MEMBER} of the group
 */
public record MembershipCreateRequest(@NotNull UUID userId) {}
