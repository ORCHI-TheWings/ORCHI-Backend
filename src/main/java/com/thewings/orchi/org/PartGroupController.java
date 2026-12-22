package com.thewings.orchi.org;

import com.thewings.orchi.common.web.ApiPaths;
import com.thewings.orchi.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Group operations, {@code /api/v1/part-groups} (specification §5.2). */
@Tag(name = "조직")
@RestController
@RequestMapping(ApiPaths.V1)
public class PartGroupController {

  private final PartGroupService partGroupService;

  PartGroupController(PartGroupService partGroupService) {
    this.partGroupService = partGroupService;
  }

  /** {@code listSubGroups} ({@code VIEWER(g)}): the direct sub-groups, as an array. */
  @GetMapping("/part-groups/{groupId}/part-groups")
  public List<PartGroupResponse> listSubGroups(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID groupId) {
    return partGroupService.listSubGroups(caller.userId(), groupId);
  }

  /** {@code createSubGroup} ({@code MANAGER(g)}): creates a sub-group with its LEADER. */
  @PostMapping("/part-groups/{groupId}/part-groups")
  @ResponseStatus(HttpStatus.CREATED)
  public ResponseEntity<PartGroupResponse> createSubGroup(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID groupId,
      @Valid @RequestBody SubGroupCreateRequest request) {
    return created(partGroupService.createSubGroup(caller.userId(), groupId, request));
  }

  /** {@code createPartGroup} ({@code AUTHENTICATED}): creates an orchestra led by the caller. */
  @PostMapping("/part-groups")
  @ResponseStatus(HttpStatus.CREATED)
  public ResponseEntity<PartGroupResponse> createPartGroup(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @Valid @RequestBody PartGroupCreateRequest request) {
    return created(partGroupService.createPartGroup(caller.userId(), request));
  }

  /** {@code getPartGroup} ({@code VIEWER(g)}). */
  @GetMapping("/part-groups/{groupId}")
  public PartGroupResponse getPartGroup(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID groupId) {
    return partGroupService.getPartGroup(caller.userId(), groupId);
  }

  /** {@code updatePartGroup} ({@code MANAGER(g)}): changes the name. */
  @PatchMapping("/part-groups/{groupId}")
  public PartGroupResponse updatePartGroup(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID groupId,
      @Valid @RequestBody PartGroupUpdateRequest request) {
    return partGroupService.updatePartGroup(caller.userId(), groupId, request);
  }

  /** {@code assignLeader} ({@code MANAGER(g)}): hands the LEADER role to an active member. */
  @PostMapping("/part-groups/{groupId}/assign-leader")
  public PartGroupResponse assignLeader(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID groupId,
      @Valid @RequestBody AssignLeaderRequest request) {
    return partGroupService.assignLeader(caller.userId(), groupId, request);
  }

  /** {@code deleteGroup} ({@code MANAGER(g)}): discards a group whose only member is its LEADER. */
  @PostMapping("/part-groups/{groupId}/delete-group")
  public PartGroupResponse deleteGroup(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID groupId) {
    return partGroupService.deleteGroup(caller.userId(), groupId);
  }

  private static ResponseEntity<PartGroupResponse> created(PartGroupResponse group) {
    return ResponseEntity.created(ApiPaths.location("/part-groups/{groupId}", group.groupId()))
        .body(group);
  }
}
