package com.thewings.orchi.score;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/**
 * Body of {@code POST /part-groups/{groupId}/scores}.
 *
 * @param title score title
 * @param songTitle song title
 * @param sourceType origin of the score; it cannot be changed later
 */
public record ScoreCreateRequest(
    @NotBlank String title, @NotBlank String songTitle, @NotNull SourceType sourceType) {}
