package com.thewings.orci.score.version;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Body of {@code POST /scores/{scoreId}/score-versions}.
 *
 * @param changeSummary optional summary of changes
 */
@Schema(name = "ScoreVersionCreateRequest")
public record ScoreVersionCreateRequest(String changeSummary) {}
