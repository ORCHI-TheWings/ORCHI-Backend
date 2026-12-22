package com.thewings.orchi.notation;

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
 */
@Schema(name = "Measure")
public record MeasureResponse(
    UUID measureId,
    UUID versionId,
    UUID scorePartId,
    String stableKey,
    String displayNumber,
    int playOrder,
    boolean isExcluded) {

  /** Returns the API response of {@code measure}. */
  public static MeasureResponse of(Measure measure) {
    return new MeasureResponse(
        measure.getId(),
        measure.getVersionId(),
        measure.getScorePartId(),
        measure.getStableKey(),
        measure.getDisplayNumber(),
        measure.getPlayOrder(),
        measure.isExcluded());
  }
}
