package com.thewings.orchi.org.announcement;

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
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Announcement operations, {@code /api/v1/announcements} and its lists (specification §5.4). An
 * announcement cannot be edited.
 */
@Tag(name = "조직")
@RestController
@RequestMapping(ApiPaths.V1)
public class AnnouncementController {

  private final AnnouncementService announcementService;

  AnnouncementController(AnnouncementService announcementService) {
    this.announcementService = announcementService;
  }

  /**
   * {@code listGroupAnnouncements} ({@code VIEWER(g)}): the group's announcements, newest first.
   */
  @GetMapping("/part-groups/{groupId}/announcements")
  public AnnouncementPage listGroupAnnouncements(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID groupId,
      @Valid @ParameterObject PageParams paging) {
    return announcementService.listGroupAnnouncements(caller.userId(), groupId, paging);
  }

  /** {@code createAnnouncement} ({@code MANAGER(g)}): posts an announcement to the group. */
  @PostMapping("/part-groups/{groupId}/announcements")
  @ResponseStatus(HttpStatus.CREATED)
  public ResponseEntity<AnnouncementResponse> createAnnouncement(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID groupId,
      @Valid @RequestBody AnnouncementCreateRequest request) {
    AnnouncementResponse announcement =
        announcementService.createAnnouncement(caller.userId(), groupId, request);
    return ResponseEntity.created(
            ApiPaths.location("/announcements/{announcementId}", announcement.announcementId()))
        .body(announcement);
  }

  /**
   * {@code listUserAnnouncements} ({@code SELF}): the announcements to the caller's groups and
   * their ancestors, newest first.
   */
  @GetMapping("/users/{userId}/announcements")
  public AnnouncementPage listUserAnnouncements(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID userId,
      @Valid @ParameterObject PageParams paging) {
    return announcementService.listUserAnnouncements(caller.userId(), userId, paging);
  }

  /** {@code getAnnouncement} ({@code VIEWER(group)}). */
  @GetMapping("/announcements/{announcementId}")
  public AnnouncementResponse getAnnouncement(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID announcementId) {
    return announcementService.getAnnouncement(caller.userId(), announcementId);
  }

  /** {@code deleteAnnouncement} ({@code AUTHOR(a) ∨ MANAGER(group)}): deletes the row. */
  @DeleteMapping("/announcements/{announcementId}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void deleteAnnouncement(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID announcementId) {
    announcementService.deleteAnnouncement(caller.userId(), announcementId);
  }
}
