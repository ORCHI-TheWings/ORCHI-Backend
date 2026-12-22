package com.thewings.orchi.org;

import jakarta.validation.constraints.Pattern;

/**
 * Body of {@code PATCH /part-groups/{groupId}}. Only the fields present change.
 *
 * @param name new group name; not blank
 */
public record PartGroupUpdateRequest(
    @Pattern(regexp = "(?s).*\\S.*", message = "must not be blank") String name) {}
