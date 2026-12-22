package com.thewings.orchi.notation.annotation;

import com.thewings.orchi.common.json.JsonPayloads;
import com.thewings.orchi.notation.Annotation;
import com.thewings.orchi.notation.AnnotationType;
import com.thewings.orchi.notation.AnnotationVisibility;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Map;
import java.util.UUID;

/**
 * Schema {@code Annotation}: a visual annotation on a score version.
 *
 * @param annotationId the annotation
 * @param versionId the score version
 * @param authorId author of the annotation, or {@code null}
 * @param measureId linked measure of the same version, or {@code null}
 * @param sourcePosition original page and coordinate JSON object
 * @param annotationType kind of annotation
 * @param contentPayload text, stroke or marking payload JSON object
 * @param visibility who sees the annotation
 * @param detached {@code true} when carried over on publish without a matching measure
 */
@Schema(name = "Annotation")
public record AnnotationResponse(
    UUID annotationId,
    UUID versionId,
    UUID authorId,
    UUID measureId,
    Map<String, Object> sourcePosition,
    AnnotationType annotationType,
    Map<String, Object> contentPayload,
    AnnotationVisibility visibility,
    boolean detached) {

  /** Returns the API response of {@code annotation}. */
  public static AnnotationResponse of(Annotation annotation, JsonPayloads jsonPayloads) {
    return new AnnotationResponse(
        annotation.getId(),
        annotation.getVersionId(),
        annotation.getAuthorId(),
        annotation.getMeasureId(),
        jsonPayloads.read(annotation.getSourcePosition()),
        annotation.getAnnotationType(),
        jsonPayloads.read(annotation.getContentPayload()),
        annotation.getVisibility(),
        annotation.isDetached());
  }
}
