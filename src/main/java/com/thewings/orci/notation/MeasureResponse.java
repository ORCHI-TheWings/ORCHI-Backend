package com.thewings.orci.notation;

import com.thewings.orci.common.json.JsonPayloads;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

/**
 * Schema {@code Measure}: one measure of a part in a score version.
 *
 * @param measureId the measure
 * @param versionId the owning version
 * @param scorePartId the part
 * @param stableKey key matching the measure across versions
 * @param displayNumber displayed measure number
 * @param playOrder position in the default playing order
 * @param isExcluded whether the measure is excluded from default playback
 * @param sourcePosition position in the original score, or {@code null} for a measure recognized
 *     before positions were stored
 */
@Schema(name = "Measure")
public record MeasureResponse(
    UUID measureId,
    UUID versionId,
    UUID scorePartId,
    String stableKey,
    String displayNumber,
    int playOrder,
    boolean isExcluded,
    MeasureSourcePositionResponse sourcePosition) {

  /** Returns the API response of {@code measure}. */
  public static MeasureResponse of(Measure measure, JsonPayloads jsonPayloads) {
    String stored = measure.getSourcePosition();
    return new MeasureResponse(
        measure.getId(),
        measure.getVersionId(),
        measure.getScorePartId(),
        measure.getStableKey(),
        measure.getDisplayNumber(),
        measure.getPlayOrder(),
        measure.isExcluded(),
        stored == null ? null : MeasureSourcePositionResponse.of(jsonPayloads.read(stored)));
  }
}
