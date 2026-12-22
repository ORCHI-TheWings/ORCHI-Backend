package com.thewings.orchi.notation.annotation;

import com.thewings.orchi.common.error.ApiErrorCode;
import com.thewings.orchi.common.error.DomainException;
import com.thewings.orchi.common.error.HttpProblem;
import com.thewings.orchi.common.json.JsonPayloads;
import com.thewings.orchi.notation.Annotation;
import com.thewings.orchi.notation.AnnotationVisibility;
import com.thewings.orchi.notation.MeasureRepository;
import com.thewings.orchi.score.Score;
import com.thewings.orchi.score.ScoreLock;
import com.thewings.orchi.score.ScoreRepository;
import com.thewings.orchi.score.ScoreVersion;
import com.thewings.orchi.score.access.ScoreAccess;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Annotation operations ({@code /score-versions/{versionId}/annotations} and {@code
 * /annotations/{annotationId}}).
 *
 * <p>Every write acquires {@link ScoreLock} before reading mutable version or annotation state so
 * that publishing cannot race with {@code PRIVATE} annotation writes on the previously active
 * version (E-20).
 */
@Service
public class AnnotationService {

  private final AnnotationRepository annotations;
  private final MeasureRepository measures;
  private final ScoreRepository scores;
  private final ScoreLock scoreLock;
  private final ScoreAccess scoreAccess;
  private final JsonPayloads jsonPayloads;

  AnnotationService(
      AnnotationRepository annotations,
      MeasureRepository measures,
      ScoreRepository scores,
      ScoreLock scoreLock,
      ScoreAccess scoreAccess,
      JsonPayloads jsonPayloads) {
    this.annotations = annotations;
    this.measures = measures;
    this.scores = scores;
    this.scoreLock = scoreLock;
    this.scoreAccess = scoreAccess;
    this.jsonPayloads = jsonPayloads;
  }

  /**
   * Lists all {@code SHARED} annotations of {@code versionId} together with {@code callerId}'s own
   * {@code PRIVATE} annotations ({@code VERSION_VIEWER(v)}).
   */
  @Transactional(readOnly = true)
  public List<AnnotationResponse> listAnnotations(UUID callerId, UUID versionId) {
    scoreAccess.requireVersionViewer(callerId, versionId);
    return annotations.findVisibleByVersionId(versionId, callerId).stream()
        .map(annotation -> AnnotationResponse.of(annotation, jsonPayloads))
        .toList();
  }

  /**
   * Creates an annotation on {@code versionId}: {@code SHARED} requires {@code AUTHOR(v)} on a
   * {@code DRAFT} version; {@code PRIVATE} requires {@code VERSION_VIEWER(v)} on an {@code ACTIVE}
   * version.
   *
   * @throws DomainException {@code 404} when the version is outside the caller's view; {@code 403}
   *     when creating a {@code SHARED} annotation without being the version's author; {@code 409
   *     NOT_DRAFT} or {@code 409 NOT_ACTIVE} when the version status does not match {@code
   *     visibility}; {@code 400 INVALID_REFERENCE} when {@code measureId} does not belong to {@code
   *     versionId}
   */
  @Transactional
  public AnnotationResponse createAnnotation(
      UUID callerId, UUID versionId, AnnotationCreateRequest request) {
    ScoreVersion version = scoreLock.acquireVersion(versionId);
    Score score =
        scores
            .findById(version.getScoreId())
            .orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));

    if (request.visibility() == AnnotationVisibility.SHARED) {
      scoreAccess.requireAuthor(callerId, version, score);
      if (!version.isDraft()) {
        throw new DomainException(ApiErrorCode.NOT_DRAFT);
      }
    } else {
      scoreAccess.requireVersionViewer(callerId, version, score);
      if (!version.isActive()) {
        throw new DomainException(ApiErrorCode.NOT_ACTIVE);
      }
    }

    requireMeasureInVersion(request.measureId(), versionId);

    Annotation created =
        new Annotation(
            versionId,
            callerId,
            request.measureId(),
            jsonPayloads.write(request.sourcePosition()),
            request.annotationType(),
            jsonPayloads.write(request.contentPayload()),
            request.visibility());
    annotations.saveAndFlush(created);
    return AnnotationResponse.of(created, jsonPayloads);
  }

  /**
   * Returns one annotation: {@code SHARED} requires {@code VERSION_VIEWER(v)}; {@code PRIVATE}
   * requires {@code AUTHOR(a) ∧ VERSION_VIEWER(v)} (other users' {@code PRIVATE} annotations return
   * {@code 404}).
   */
  @Transactional(readOnly = true)
  public AnnotationResponse getAnnotation(UUID callerId, UUID annotationId) {
    Annotation annotation =
        annotations
            .findById(annotationId)
            .orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
    scoreAccess.requireVersionViewer(callerId, annotation.getVersionId());
    if (annotation.isPrivate() && !annotation.isAuthoredBy(callerId)) {
      throw new DomainException(HttpProblem.NOT_FOUND);
    }
    return AnnotationResponse.of(annotation, jsonPayloads);
  }

  /**
   * Updates editable fields of {@code annotationId} ({@code AUTHOR(a)}). {@code SHARED} annotations
   * are editable only on {@code DRAFT} versions ({@code 409 NOT_DRAFT}); {@code PRIVATE}
   * annotations only on {@code ACTIVE} versions ({@code 409 NOT_ACTIVE}).
   *
   * @throws IllegalArgumentException when {@code detached} is {@code true} (HTTP requests are
   *     rejected with {@code 400} by bean validation before reaching this method)
   * @throws DomainException {@code 404} when not visible; {@code 403} when not the author; {@code
   *     409 NOT_DRAFT} or {@code 409 NOT_ACTIVE} on wrong version status; {@code 400
   *     INVALID_REFERENCE} when {@code measureId} does not belong to the annotation's version
   */
  @Transactional
  public AnnotationResponse updateAnnotation(
      UUID callerId, UUID annotationId, AnnotationUpdateRequest request) {
    if (Boolean.TRUE.equals(request.getDetached())) {
      throw new IllegalArgumentException("detached must be false");
    }
    UUID versionId =
        annotations
            .findVersionIdById(annotationId)
            .orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
    ScoreVersion version = scoreLock.acquireVersion(versionId);
    Score score =
        scores
            .findById(version.getScoreId())
            .orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
    Annotation annotation =
        annotations
            .findById(annotationId)
            .orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));

    requireEditableAnnotation(callerId, annotation, version, score);

    if (request.isMeasureIdPresent()) {
      requireMeasureInVersion(request.getMeasureId(), version.getId());
      annotation.changeMeasure(request.getMeasureId());
    }
    if (request.getSourcePosition() != null) {
      annotation.updateSourcePosition(jsonPayloads.write(request.getSourcePosition()));
    }
    if (request.getContentPayload() != null) {
      annotation.updateContentPayload(jsonPayloads.write(request.getContentPayload()));
    }
    if (Boolean.FALSE.equals(request.getDetached())) {
      annotation.clearDetached();
    }
    annotations.flush();
    return AnnotationResponse.of(annotation, jsonPayloads);
  }

  /**
   * Deletes {@code annotationId} ({@code AUTHOR(a)}). {@code SHARED} annotations can be deleted
   * only on {@code DRAFT} versions ({@code 409 NOT_DRAFT}); {@code PRIVATE} annotations only on
   * {@code ACTIVE} versions ({@code 409 NOT_ACTIVE}).
   */
  @Transactional
  public void deleteAnnotation(UUID callerId, UUID annotationId) {
    UUID versionId =
        annotations
            .findVersionIdById(annotationId)
            .orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
    ScoreVersion version = scoreLock.acquireVersion(versionId);
    Score score =
        scores
            .findById(version.getScoreId())
            .orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
    Annotation annotation =
        annotations
            .findById(annotationId)
            .orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));

    requireEditableAnnotation(callerId, annotation, version, score);

    annotations.delete(annotation);
    annotations.flush();
  }

  private void requireEditableAnnotation(
      UUID callerId, Annotation annotation, ScoreVersion version, Score score) {
    scoreAccess.requireVersionViewer(callerId, version, score);
    if (annotation.isPrivate() && !annotation.isAuthoredBy(callerId)) {
      throw new DomainException(HttpProblem.NOT_FOUND);
    }
    if (!annotation.isAuthoredBy(callerId)) {
      throw new DomainException(HttpProblem.FORBIDDEN);
    }
    if (annotation.isShared() && !version.isDraft()) {
      throw new DomainException(ApiErrorCode.NOT_DRAFT);
    }
    if (annotation.isPrivate() && !version.isActive()) {
      throw new DomainException(ApiErrorCode.NOT_ACTIVE);
    }
  }

  private void requireMeasureInVersion(UUID measureId, UUID versionId) {
    if (measureId == null) {
      return;
    }
    boolean belongs = measures.findVersionIdById(measureId).filter(versionId::equals).isPresent();
    if (!belongs) {
      throw new DomainException(ApiErrorCode.INVALID_REFERENCE);
    }
  }
}
