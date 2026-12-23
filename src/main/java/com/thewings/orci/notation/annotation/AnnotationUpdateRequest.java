package com.thewings.orci.notation.annotation;

import com.fasterxml.jackson.annotation.JsonIgnore;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertFalse;
import java.util.Map;
import java.util.UUID;

/**
 * Body of {@code PATCH /annotations/{annotationId}}, for {@code PRIVATE} annotations. Only the
 * fields present change.
 *
 * <p>{@code measureId} may be sent as {@code null} to unlink the measure, so an absent field must
 * be told apart from an explicit {@code null}. This class records whether JSON deserialization
 * called {@link #setMeasureId}. {@code detached} accepts only {@code false} to acknowledge keeping
 * a detached annotation.
 */
@Schema(name = "AnnotationUpdateRequest")
public final class AnnotationUpdateRequest {

  private UUID measureId;

  private boolean measureIdPresent;

  private Map<String, Object> sourcePosition;

  private Map<String, Object> contentPayload;

  @AssertFalse(message = "must be false")
  @Schema(allowableValues = "false")
  private Boolean detached;

  /**
   * Returns the new measure; {@code null} means unlink when {@link #isMeasureIdPresent} and no
   * change otherwise.
   */
  public UUID getMeasureId() {
    return measureId;
  }

  /**
   * Sets the new measure and marks the field as present.
   *
   * @param measureId a measure of the same version, or {@code null} to unlink
   */
  public void setMeasureId(UUID measureId) {
    this.measureId = measureId;
    this.measureIdPresent = true;
  }

  /** Reports whether the body had a {@code measureId} field, {@code null} included. */
  @JsonIgnore
  public boolean isMeasureIdPresent() {
    return measureIdPresent;
  }

  /** Returns the new source position, or {@code null} when unchanged. */
  public Map<String, Object> getSourcePosition() {
    return sourcePosition;
  }

  /** Sets the new source position JSON object. */
  public void setSourcePosition(Map<String, Object> sourcePosition) {
    this.sourcePosition = sourcePosition;
  }

  /** Returns the new content payload, or {@code null} when unchanged. */
  public Map<String, Object> getContentPayload() {
    return contentPayload;
  }

  /** Sets the new content payload JSON object. */
  public void setContentPayload(Map<String, Object> contentPayload) {
    this.contentPayload = contentPayload;
  }

  /** Returns {@code Boolean.FALSE} to clear the detached flag, or {@code null} when unchanged. */
  public Boolean getDetached() {
    return detached;
  }

  /** Sets the detached flag; only {@code false} is allowed. */
  public void setDetached(Boolean detached) {
    this.detached = detached;
  }
}
