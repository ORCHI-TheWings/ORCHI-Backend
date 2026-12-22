package com.thewings.orchi.org.announcement;

import com.thewings.orchi.org.Announcement;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

/**
 * Schema {@code Announcement}: an announcement to a group and its sub-groups.
 *
 * @param announcementId the announcement
 * @param groupId the group it was posted to; it also reaches the sub-groups
 * @param authorId the user who posted it
 * @param body text
 * @param createdAt when it was posted
 */
@Schema(name = "Announcement")
public record AnnouncementResponse(
    UUID announcementId, UUID groupId, UUID authorId, String body, Instant createdAt) {

  /** Returns the response of {@code announcement}. */
  public static AnnouncementResponse of(Announcement announcement) {
    return new AnnouncementResponse(
        announcement.getId(),
        announcement.getGroupId(),
        announcement.getAuthorId(),
        announcement.getBody(),
        announcement.getCreatedAt());
  }
}
