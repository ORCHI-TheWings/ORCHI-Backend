package com.thewings.orchi.org;

import jakarta.validation.constraints.NotNull;
import java.util.UUID;

/**
 * Body of {@code POST /memberships/{membershipId}/move}.
 *
 * @param targetGroupId the active group of the same tree that the membership moves to
 */
public record MembershipMoveRequest(@NotNull UUID targetGroupId) {}
