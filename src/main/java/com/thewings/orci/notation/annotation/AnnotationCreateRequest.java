package com.thewings.orci.notation.annotation;

import com.thewings.orci.notation.AnnotationType;
import com.thewings.orci.notation.AnnotationVisibility;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import java.util.Map;
import java.util.UUID;

/**
 * Body of {@code POST /score-versions/{versionId}/annotations} ({@code annotate(...)}).
 *
 * @param measureId optional measure belonging to the same version
 * @param sourcePosition page and coordinates in the original score
 * @param annotationType kind of annotation (immutable after creation)
 * @param contentPayload text, stroke or marking data
 * @param visibility must be {@code PRIVATE}; shared annotations are added by saving score edits
 */
@Schema(name = "AnnotationCreateRequest")
public record AnnotationCreateRequest(
    UUID measureId,
    @NotNull Map<String, Object> sourcePosition,
    @NotNull AnnotationType annotationType,
    @NotNull Map<String, Object> contentPayload,
    @NotNull @PrivateOnly @Schema(allowableValues = "PRIVATE") AnnotationVisibility visibility) {}
