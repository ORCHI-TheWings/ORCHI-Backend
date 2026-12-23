package com.thewings.orci.score;

import jakarta.validation.constraints.Pattern;

/**
 * Body of {@code PATCH /scores/{scoreId}}. A missing title stays as it is; {@code sourceType} and
 * any other field are ignored.
 *
 * @param title new score title; not blank
 */
public record ScoreUpdateRequest(
    @Pattern(regexp = "(?s).*\\S.*", message = "must not be blank") String title) {}
