package com.thewings.orchi.org;

import com.thewings.orchi.common.page.PageParams;
import com.thewings.orchi.common.web.ApiPaths;
import com.thewings.orchi.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Membership operations, {@code /api/v1/memberships} and its lists (specification §5.3). */
@Tag(name = "조직")
@RestController
@RequestMapping(ApiPaths.V1)
public class MembershipController {

  private final MembershipService membershipService;

  MembershipController(MembershipService membershipService) {
    this.membershipService = membershipService;
  }

  /** {@code listGroupMemberships} ({@code VIEWER(g)}): the active members of the group. */
  @GetMapping("/part-groups/{groupId}/memberships")
  public MembershipPage listGroupMemberships(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID groupId,
      @Valid @ParameterObject PageParams paging) {
    return membershipService.listGroupMemberships(caller.userId(), groupId, paging);
  }

  /** {@code createMembership} ({@code MANAGER(g)}): adds a user to the group as a MEMBER. */
  @PostMapping("/part-groups/{groupId}/memberships")
  @ResponseStatus(HttpStatus.CREATED)
  public ResponseEntity<MembershipResponse> createMembership(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID groupId,
      @Valid @RequestBody MembershipCreateRequest request) {
    MembershipResponse membership =
        membershipService.createMembership(caller.userId(), groupId, request);
    return ResponseEntity.created(
            ApiPaths.location("/memberships/{membershipId}", membership.membershipId()))
        .body(membership);
  }

  /** {@code listUserMemberships} ({@code SELF}): the caller's own active memberships. */
  @GetMapping("/users/{userId}/memberships")
  public MembershipPage listUserMemberships(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID userId,
      @Valid @ParameterObject PageParams paging) {
    return membershipService.listUserMemberships(caller.userId(), userId, paging);
  }

  /** {@code getMembership} ({@code SELF ∨ VIEWER(group)}). */
  @GetMapping("/memberships/{membershipId}")
  public MembershipResponse getMembership(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID membershipId) {
    return membershipService.getMembership(caller.userId(), membershipId);
  }

  /** {@code leaveMembership} ({@code SELF}): ends the caller's own membership. */
  @PostMapping("/memberships/{membershipId}/leave")
  public MembershipResponse leaveMembership(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID membershipId) {
    return membershipService.leaveMembership(caller.userId(), membershipId);
  }

  /** {@code removeMembership} ({@code MANAGER(group)}): ends another user's membership. */
  @PostMapping("/memberships/{membershipId}/remove")
  public MembershipResponse removeMembership(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID membershipId) {
    return membershipService.removeMembership(caller.userId(), membershipId);
  }

  /**
   * {@code moveMembership} ({@code MANAGER(source) ∧ MANAGER(target)}): moves a membership within
   * its tree.
   */
  @PostMapping("/memberships/{membershipId}/move")
  public MembershipResponse moveMembership(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID membershipId,
      @Valid @RequestBody MembershipMoveRequest request) {
    return membershipService.moveMembership(caller.userId(), membershipId, request);
  }
}
