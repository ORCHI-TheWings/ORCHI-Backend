package com.thewings.orci.notation.editing;

import com.thewings.orci.notation.AnnotationType;
import com.thewings.orci.score.VersionStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Body of {@code POST /score-versions/{versionId}/save-edits}. Every ID belongs to the version in
 * the path. Missing or {@code null} groups and lists mean no edits of that kind.
 *
 * @param baseVersionStatus status of the path version when the editor was opened
 * @param changeSummary optional summary of the changes
 * @param measures measures to exclude or include
 * @param musicElements musical elements to add, correct or delete
 * @param annotations shared annotations to add or delete
 */
@Schema(name = "ScoreEditSaveRequest")
public record ScoreEditSaveRequest(
    @NotNull @EditableBaseStatus @Schema(allowableValues = {"DRAFT", "ACTIVE"})
        VersionStatus baseVersionStatus,
    String changeSummary,
    List<@Valid @NotNull MeasureEdit> measures,
    @Valid MusicElementEdits musicElements,
    @Valid AnnotationEdits annotations) {

  /** Replaces missing groups and lists with empty ones. */
  public ScoreEditSaveRequest {
    measures = emptyIfNull(measures);
    musicElements = musicElements == null ? new MusicElementEdits(null, null, null) : musicElements;
    annotations = annotations == null ? new AnnotationEdits(null, null) : annotations;
  }

  /** Reports whether the request changes anything in the score. */
  boolean hasEdits() {
    return !(measures.isEmpty()
        && musicElements.create().isEmpty()
        && musicElements.update().isEmpty()
        && musicElements.delete().isEmpty()
        && annotations.create().isEmpty()
        && annotations.delete().isEmpty());
  }

  private static <T> List<T> emptyIfNull(List<T> list) {
    return list == null ? List.of() : list;
  }

  /**
   * New exclusion state of one measure.
   *
   * @param measureId the measure
   * @param isExcluded whether the measure is excluded from default playback
   */
  @Schema(name = "MeasureEdit")
  public record MeasureEdit(@NotNull UUID measureId, @NotNull Boolean isExcluded) {}

  /**
   * Edits of musical elements.
   *
   * @param create symbols to add
   * @param update elements to correct
   * @param delete IDs of the symbols to delete
   */
  @Schema(name = "MusicElementEdits")
  public record MusicElementEdits(
      List<@Valid @NotNull MusicElementAddition> create,
      List<@Valid @NotNull MusicElementCorrection> update,
      List<@NotNull UUID> delete) {

    /** Replaces missing lists with empty ones. */
    public MusicElementEdits {
      create = emptyIfNull(create);
      update = emptyIfNull(update);
      delete = emptyIfNull(delete);
    }
  }

  /**
   * Symbol to add to a measure.
   *
   * @param measureId the measure
   * @param beatOffset position within the measure
   * @param duration symbol duration
   * @param valuePayload symbol value JSON object
   * @param sourcePosition original page and coordinate JSON object
   */
  @Schema(name = "MusicElementAddition")
  public record MusicElementAddition(
      @NotNull UUID measureId,
      @NotNull Double beatOffset,
      @NotNull Double duration,
      @NotNull Map<String, Object> valuePayload,
      @NotNull Map<String, Object> sourcePosition) {}

  /**
   * Correction of one element. At least one field besides {@code elementId} is required; missing
   * fields keep their value.
   *
   * @param elementId the element
   * @param valuePayload new element value JSON object
   * @param beatOffset new position within the measure
   * @param duration new duration
   */
  @Schema(name = "MusicElementCorrection")
  @AnyCorrectedField
  public record MusicElementCorrection(
      @NotNull UUID elementId,
      Map<String, Object> valuePayload,
      Double beatOffset,
      Double duration) {}

  /**
   * Edits of shared annotations.
   *
   * @param create shared annotations to add
   * @param delete IDs of the shared annotations to delete
   */
  @Schema(name = "AnnotationEdits")
  public record AnnotationEdits(
      List<@Valid @NotNull SharedAnnotationAddition> create, List<@NotNull UUID> delete) {

    /** Replaces missing lists with empty ones. */
    public AnnotationEdits {
      create = emptyIfNull(create);
      delete = emptyIfNull(delete);
    }
  }

  /**
   * Shared annotation to add, authored by the caller.
   *
   * @param measureId linked measure, or {@code null}
   * @param sourcePosition page and coordinates in the original score
   * @param annotationType kind of annotation
   * @param contentPayload text, stroke or marking data
   */
  @Schema(name = "SharedAnnotationAddition")
  public record SharedAnnotationAddition(
      UUID measureId,
      @NotNull Map<String, Object> sourcePosition,
      @NotNull AnnotationType annotationType,
      @NotNull Map<String, Object> contentPayload) {}
}
