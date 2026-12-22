package com.thewings.orchi.score;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

/**
 * Schema {@code Score}: a score owned by a group.
 *
 * @param scoreId the score
 * @param groupId the owning group
 * @param title score title
 * @param songTitle song title
 * @param sourceType origin of the score; it does not change after creation
 */
@Schema(name = "Score")
public record ScoreResponse(
    UUID scoreId, UUID groupId, String title, String songTitle, SourceType sourceType) {

  /** Returns the response of {@code score}. */
  public static ScoreResponse of(Score score) {
    return new ScoreResponse(
        score.getId(),
        score.getGroupId(),
        score.getTitle(),
        score.getSongTitle(),
        score.getSourceType());
  }
}
