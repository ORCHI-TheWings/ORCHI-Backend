package com.thewings.orchi.score.version;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Body of {@code PATCH /score-versions/{versionId}}. Only {@code changeSummary} may be changed, and
 * only while the version is {@code DRAFT}.
 *
 * @param changeSummary new change summary
 */
@Schema(name = "ScoreVersionUpdateRequest")
public record ScoreVersionUpdateRequest(String changeSummary) {}
