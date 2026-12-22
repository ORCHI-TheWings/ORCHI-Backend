package com.thewings.orchi.score;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

/**
 * Schema {@code ScorePart}: a performance part (voice) of a score.
 *
 * @param scorePartId the part
 * @param scoreId the score it belongs to
 * @param instrumentId its instrument, or {@code null}
 * @param partName part name
 */
@Schema(name = "ScorePart")
public record ScorePartResponse(
    UUID scorePartId, UUID scoreId, UUID instrumentId, String partName) {

  /** Returns the response of {@code part}. */
  public static ScorePartResponse of(ScorePart part) {
    return new ScorePartResponse(
        part.getId(), part.getScoreId(), part.getInstrumentId(), part.getPartName());
  }
}
