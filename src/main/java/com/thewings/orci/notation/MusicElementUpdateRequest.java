package com.thewings.orci.notation;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Map;

/**
 * Body of {@code PATCH /music-elements/{elementId}} ({@code correct(payload)}). Only fields present
 * are updated; recognition status transitions to {@code CORRECTED}.
 *
 * @param valuePayload updated element value JSON object
 * @param beatOffset updated position within the measure
 * @param duration updated duration
 */
@Schema(name = "MusicElementUpdateRequest")
public record MusicElementUpdateRequest(
    Map<String, Object> valuePayload, Double beatOffset, Double duration) {}
