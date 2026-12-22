package com.thewings.orchi.notation;

import com.thewings.orchi.common.json.JsonPayloads;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Map;
import java.util.UUID;

/**
 * Schema {@code MusicElement}: a note, rest, rehearsal letter, cue or symbol inside a measure.
 *
 * @param elementId the element
 * @param measureId the measure
 * @param stableKey key matching the element across versions
 * @param elementType kind of element
 * @param beatOffset position within the measure
 * @param duration note value or length
 * @param valuePayload element value JSON object
 * @param sourcePosition original page and coordinate JSON object
 * @param recognitionStatus recognition state
 */
@Schema(name = "MusicElement")
public record MusicElementResponse(
    UUID elementId,
    UUID measureId,
    String stableKey,
    ElementType elementType,
    double beatOffset,
    double duration,
    Map<String, Object> valuePayload,
    Map<String, Object> sourcePosition,
    RecognitionStatus recognitionStatus) {

  /** Returns the API response of {@code element}. */
  public static MusicElementResponse of(MusicElement element, JsonPayloads jsonPayloads) {
    return new MusicElementResponse(
        element.getId(),
        element.getMeasureId(),
        element.getStableKey(),
        element.getElementType(),
        element.getBeatOffset(),
        element.getDuration(),
        jsonPayloads.read(element.getValuePayload()),
        jsonPayloads.read(element.getSourcePosition()),
        element.getRecognitionStatus());
  }
}
