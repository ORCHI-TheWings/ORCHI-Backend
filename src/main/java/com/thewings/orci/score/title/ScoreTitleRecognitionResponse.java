package com.thewings.orci.score.title;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Schema {@code ScoreTitleRecognition}: the title read from a score image.
 *
 * @param title the title on one line; {@code null} when no title was found or the reading is not
 *     trusted
 */
@Schema(name = "ScoreTitleRecognition")
public record ScoreTitleRecognitionResponse(
    @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String title) {}
