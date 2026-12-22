package com.thewings.orchi.score;

import jakarta.validation.constraints.Pattern;

/**
 * Body of {@code PATCH /scores/{scoreId}}. Only the fields present change; {@code sourceType} and
 * any other field are ignored.
 *
 * @param title new score title; not blank
 * @param songTitle new song title; not blank
 */
public record ScoreUpdateRequest(
    @Pattern(regexp = "(?s).*\\S.*", message = "must not be blank") String title,
    @Pattern(regexp = "(?s).*\\S.*", message = "must not be blank") String songTitle) {}
