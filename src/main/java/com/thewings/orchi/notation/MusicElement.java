package com.thewings.orchi.notation;

import com.thewings.orchi.common.id.Ids;
import com.thewings.orchi.common.id.UuidEntity;
import jakarta.persistence.AttributeOverride;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * Note, rest, rehearsal letter, cue or symbol inside a measure.
 *
 * <p>{@code valuePayload} and {@code sourcePosition} are JSON object text stored as {@code jsonb}.
 */
@Entity
@Table(name = "music_element")
@AttributeOverride(name = "id", column = @Column(name = "element_id"))
public class MusicElement extends UuidEntity {

  @Column(name = "measure_id", nullable = false)
  private UUID measureId;

  @Column(name = "stable_key", nullable = false)
  private String stableKey;

  @Enumerated(EnumType.STRING)
  @Column(name = "element_type", nullable = false)
  private ElementType elementType;

  @Column(name = "beat_offset", nullable = false)
  private double beatOffset;

  @Column(name = "duration", nullable = false)
  private double duration;

  @JdbcTypeCode(SqlTypes.JSON)
  @Column(name = "value_payload", nullable = false)
  private String valuePayload;

  @JdbcTypeCode(SqlTypes.JSON)
  @Column(name = "source_position", nullable = false)
  private String sourcePosition;

  @Enumerated(EnumType.STRING)
  @Column(name = "recognition_status", nullable = false)
  private RecognitionStatus recognitionStatus;

  /** For JPA. */
  protected MusicElement() {}

  /**
   * Creates an element.
   *
   * @param measureId measure the element belongs to
   * @param stableKey key that matches the element across versions
   * @param elementType kind of element
   * @param beatOffset position within the measure
   * @param duration note value or length
   * @param valuePayload element value as JSON object text
   * @param sourcePosition page and coordinates in the original as JSON object text
   * @param recognitionStatus recognition state
   */
  public MusicElement(
      UUID measureId,
      String stableKey,
      ElementType elementType,
      double beatOffset,
      double duration,
      String valuePayload,
      String sourcePosition,
      RecognitionStatus recognitionStatus) {
    super(Ids.next());
    this.measureId = Objects.requireNonNull(measureId, "measureId");
    this.stableKey = Objects.requireNonNull(stableKey, "stableKey");
    this.elementType = Objects.requireNonNull(elementType, "elementType");
    this.beatOffset = beatOffset;
    this.duration = duration;
    this.valuePayload = Objects.requireNonNull(valuePayload, "valuePayload");
    this.sourcePosition = Objects.requireNonNull(sourcePosition, "sourcePosition");
    this.recognitionStatus = Objects.requireNonNull(recognitionStatus, "recognitionStatus");
  }

  public UUID getMeasureId() {
    return measureId;
  }

  public String getStableKey() {
    return stableKey;
  }

  public ElementType getElementType() {
    return elementType;
  }

  public double getBeatOffset() {
    return beatOffset;
  }

  public double getDuration() {
    return duration;
  }

  public String getValuePayload() {
    return valuePayload;
  }

  public String getSourcePosition() {
    return sourcePosition;
  }

  public RecognitionStatus getRecognitionStatus() {
    return recognitionStatus;
  }

  /**
   * Corrects editable fields of this element. Recognized elements transition to {@link
   * RecognitionStatus#CORRECTED}; user-added symbols keep {@link RecognitionStatus#USER_ADDED}.
   * Null arguments leave the corresponding field unchanged.
   *
   * @param beatOffset new beat offset within the measure, or {@code null} to keep existing
   * @param duration new duration, or {@code null} to keep existing
   * @param valuePayload new serialized JSON object payload, or {@code null} to keep existing
   */
  public void correct(Double beatOffset, Double duration, String valuePayload) {
    if (beatOffset != null) {
      this.beatOffset = beatOffset;
    }
    if (duration != null) {
      this.duration = duration;
    }
    if (valuePayload != null) {
      this.valuePayload = valuePayload;
    }
    if (this.recognitionStatus != RecognitionStatus.USER_ADDED) {
      this.recognitionStatus = RecognitionStatus.CORRECTED;
    }
  }
}
