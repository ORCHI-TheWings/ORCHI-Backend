package com.thewings.orchi.score.version;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

/**
 * Body of {@code POST /scores/{scoreId}/score-versions}.
 *
 * @param baseVersionId active version to derive from, or {@code null} for the first version of the
 *     score
 * @param changeSummary optional summary of changes
 */
@Schema(name = "ScoreVersionCreateRequest")
public record ScoreVersionCreateRequest(UUID baseVersionId, String changeSummary) {}
