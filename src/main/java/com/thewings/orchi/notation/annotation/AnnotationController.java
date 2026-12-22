package com.thewings.orchi.notation.annotation;

import com.thewings.orchi.common.web.ApiPaths;
import com.thewings.orchi.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Annotation operations, {@code /api/v1/score-versions/{versionId}/annotations} and {@code
 * /api/v1/annotations/{annotationId}} (specification §5.13).
 */
@Tag(name = "마디/요소/필기/반주")
@RestController
@RequestMapping(ApiPaths.V1)
public class AnnotationController {

  private final AnnotationService annotationService;

  AnnotationController(AnnotationService annotationService) {
    this.annotationService = annotationService;
  }

  /**
   * {@code listAnnotations} ({@code VERSION_VIEWER(v)}): lists all {@code SHARED} annotations and
   * the caller's own {@code PRIVATE} annotations of a score version.
   */
  @GetMapping("/score-versions/{versionId}/annotations")
  public List<AnnotationResponse> listAnnotations(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID versionId) {
    return annotationService.listAnnotations(caller.userId(), versionId);
  }

  /**
   * {@code createAnnotation} ({@code SHARED}: {@code AUTHOR(v)}, {@code PRIVATE}: {@code
   * VERSION_VIEWER(v)}): creates an annotation on a score version.
   */
  @PostMapping("/score-versions/{versionId}/annotations")
  @ResponseStatus(HttpStatus.CREATED)
  public ResponseEntity<AnnotationResponse> createAnnotation(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID versionId,
      @Valid @RequestBody AnnotationCreateRequest request) {
    AnnotationResponse created =
        annotationService.createAnnotation(caller.userId(), versionId, request);
    return ResponseEntity.created(
            ApiPaths.location("/annotations/{annotationId}", created.annotationId()))
        .body(created);
  }

  /**
   * {@code getAnnotation} ({@code SHARED}: {@code VERSION_VIEWER(v)}, {@code PRIVATE}: {@code
   * AUTHOR(a) ∧ VERSION_VIEWER(v)}): returns one annotation.
   */
  @GetMapping("/annotations/{annotationId}")
  public AnnotationResponse getAnnotation(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID annotationId) {
    return annotationService.getAnnotation(caller.userId(), annotationId);
  }

  /** {@code updateAnnotation} ({@code AUTHOR(a)}): updates editable fields of an annotation. */
  @PatchMapping("/annotations/{annotationId}")
  public AnnotationResponse updateAnnotation(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID annotationId,
      @Valid @RequestBody AnnotationUpdateRequest request) {
    return annotationService.updateAnnotation(caller.userId(), annotationId, request);
  }

  /** {@code deleteAnnotation} ({@code AUTHOR(a)}): deletes an annotation row. */
  @DeleteMapping("/annotations/{annotationId}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void deleteAnnotation(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID annotationId) {
    annotationService.deleteAnnotation(caller.userId(), annotationId);
  }
}
