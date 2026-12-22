package com.thewings.orchi.score;

import com.thewings.orchi.org.PartGroup;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

/**
 * Schema {@code UserScoreItem}: an item of the home score list, a {@code Score} with its owning
 * group.
 *
 * @param scoreId the score
 * @param groupId the owning group
 * @param title score title
 * @param songTitle song title
 * @param sourceType origin of the score
 * @param group the owning group, {@code {groupId, name}}
 */
@Schema(name = "UserScoreItem")
public record UserScoreItemResponse(
    UUID scoreId,
    UUID groupId,
    String title,
    String songTitle,
    SourceType sourceType,
    GroupRefResponse group) {

  /**
   * Returns the item of {@code score}.
   *
   * @param score the score
   * @param owner the group that owns it
   */
  public static UserScoreItemResponse of(Score score, PartGroup owner) {
    return new UserScoreItemResponse(
        score.getId(),
        score.getGroupId(),
        score.getTitle(),
        score.getSongTitle(),
        score.getSourceType(),
        GroupRefResponse.of(owner));
  }
}
