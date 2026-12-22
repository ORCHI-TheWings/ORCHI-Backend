package com.thewings.orchi.notation;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Map;

/**
 * Body of {@code PATCH /music-elements/{elementId}} ({@code correct(payload)}). At least one field
 * must be provided; only fields present are updated. Elements with {@code USER_ADDED} keep {@code
 * USER_ADDED}, while other statuses transition to {@code CORRECTED}.
 *
 * @param valuePayload updated element value JSON object
 * @param beatOffset updated position within the measure
 * @param duration updated duration
 */
@Schema(name = "MusicElementUpdateRequest")
@NonEmptyCorrection
public record MusicElementUpdateRequest(
    Map<String, Object> valuePayload, Double beatOffset, Double duration) {

  /** Reports whether at least one editable field is present. */
  boolean hasAnyField() {
    return valuePayload != null || beatOffset != null || duration != null;
  }
}
