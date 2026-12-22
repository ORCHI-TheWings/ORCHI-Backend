package com.thewings.orchi.org.announcement;

import jakarta.validation.constraints.NotBlank;

/**
 * Body of {@code POST /part-groups/{groupId}/announcements} ({@code announce(body)}).
 *
 * @param body text of the announcement; it cannot be edited later
 */
public record AnnouncementCreateRequest(@NotBlank String body) {}
