package com.thewings.orchi.org;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

/**
 * Schema {@code Membership}: a user's membership in a group.
 *
 * @param membershipId the membership
 * @param userId the member
 * @param groupId the group; changes only by {@code moveMember}
 * @param rootGroupId the top group of the group's tree
 * @param role {@code LEADER} or {@code MEMBER}
 * @param membershipStatus {@code ACTIVE}, or {@code WITHDRAWN} once the membership ended
 */
@Schema(name = "Membership")
public record MembershipResponse(
    UUID membershipId,
    UUID userId,
    UUID groupId,
    UUID rootGroupId,
    MembershipRole role,
    MembershipStatus membershipStatus) {

  /** Returns the response of {@code membership}. */
  public static MembershipResponse of(Membership membership) {
    return new MembershipResponse(
        membership.getId(),
        membership.getUserId(),
        membership.getGroupId(),
        membership.getRootGroupId(),
        membership.getRole(),
        membership.getMembershipStatus());
  }
}
