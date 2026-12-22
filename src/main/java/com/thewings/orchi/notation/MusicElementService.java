package com.thewings.orchi.notation;

import com.thewings.orchi.common.error.ApiErrorCode;
import com.thewings.orchi.common.error.DomainException;
import com.thewings.orchi.common.error.HttpProblem;
import com.thewings.orchi.common.id.Ids;
import com.thewings.orchi.common.json.JsonPayloads;
import com.thewings.orchi.score.Readiness;
import com.thewings.orchi.score.Score;
import com.thewings.orchi.score.ScoreLock;
import com.thewings.orchi.score.ScoreRepository;
import com.thewings.orchi.score.ScoreVersion;
import com.thewings.orchi.score.ScoreVersionReadiness;
import com.thewings.orchi.score.access.ScoreAccess;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Musical element operations ({@code /score-versions/{versionId}/music-elements}, {@code
 * /measures/{measureId}/music-elements} and {@code /music-elements/{elementId}}).
 *
 * <p>All mutations acquire {@link ScoreLock} before loading mutable version or element state,
 * require {@code AUTHOR(v)} on a {@code DRAFT} version, and are rejected with {@code 409
 * VERSION_NOT_READY} while recognition is still in progress ({@code readiness == RECOGNIZING}).
 */
@Service
public class MusicElementService {

  private static final String USER_ADDED_KEY_PREFIX = "usr-";

  private final MeasureRepository measures;
  private final MusicElementRepository elements;
  private final ScoreRepository scores;
  private final ScoreLock scoreLock;
  private final ScoreAccess scoreAccess;
  private final ScoreVersionReadiness readiness;
  private final JsonPayloads jsonPayloads;

  MusicElementService(
      MeasureRepository measures,
      MusicElementRepository elements,
      ScoreRepository scores,
      ScoreLock scoreLock,
      ScoreAccess scoreAccess,
      ScoreVersionReadiness readiness,
      JsonPayloads jsonPayloads) {
    this.measures = measures;
    this.elements = elements;
    this.scores = scores;
    this.scoreLock = scoreLock;
    this.scoreAccess = scoreAccess;
    this.readiness = readiness;
    this.jsonPayloads = jsonPayloads;
  }

  /**
   * Lists all elements belonging to {@code versionId}, optionally filtered by {@code scorePartId}
   * ({@code VERSION_VIEWER(v)}).
   */
  @Transactional(readOnly = true)
  public List<MusicElementResponse> listMusicElements(
      UUID callerId, UUID versionId, UUID scorePartId) {
    scoreAccess.requireVersionViewer(callerId, versionId);
    List<MusicElement> found =
        scorePartId == null
            ? elements.findByVersionId(versionId)
            : elements.findByVersionIdAndScorePartId(versionId, scorePartId);
    return found.stream().map(element -> MusicElementResponse.of(element, jsonPayloads)).toList();
  }

  /** Returns one element ({@code VERSION_VIEWER(v)}). */
  @Transactional(readOnly = true)
  public MusicElementResponse getMusicElement(UUID callerId, UUID elementId) {
    MusicElement element =
        elements.findById(elementId).orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
    UUID versionId =
        measures
            .findVersionIdById(element.getMeasureId())
            .orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
    scoreAccess.requireVersionViewer(callerId, versionId);
    return MusicElementResponse.of(element, jsonPayloads);
  }

  /**
   * Adds a {@code SYMBOL} element to {@code measureId} ({@code AUTHOR(v)}).
   *
   * @throws IllegalArgumentException when {@code elementType} is not {@code SYMBOL} (HTTP requests
   *     are rejected with {@code 400} by bean validation before reaching this method)
   * @throws DomainException {@code 409 NOT_DRAFT} when the version is not a {@code DRAFT}; {@code
   *     409 VERSION_NOT_READY} while recognition is still in progress
   */
  @Transactional
  public MusicElementResponse createMusicElement(
      UUID callerId, UUID measureId, MusicElementCreateRequest request) {
    if (request.elementType() != ElementType.SYMBOL) {
      throw new IllegalArgumentException("elementType must be SYMBOL");
    }
    UUID versionId =
        measures
            .findVersionIdById(measureId)
            .orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
    lockAndRequireEditableDraft(callerId, versionId);
    if (!measures.existsById(measureId)) {
      throw new DomainException(HttpProblem.NOT_FOUND);
    }

    MusicElement created =
        new MusicElement(
            measureId,
            USER_ADDED_KEY_PREFIX + Ids.next(),
            ElementType.SYMBOL,
            request.beatOffset(),
            request.duration(),
            jsonPayloads.write(request.valuePayload()),
            jsonPayloads.write(request.sourcePosition()),
            RecognitionStatus.USER_ADDED);
    elements.saveAndFlush(created);
    return MusicElementResponse.of(created, jsonPayloads);
  }

  /**
   * Corrects an element ({@code correct(payload)}) on an editable {@code DRAFT} version ({@code
   * AUTHOR(v)}). User-added symbols keep {@code USER_ADDED}; all other statuses transition to
   * {@code CORRECTED}.
   *
   * @throws IllegalArgumentException when no editable field is provided (HTTP requests are rejected
   *     with {@code 400} by bean validation before reaching this method)
   * @throws DomainException {@code 409 NOT_DRAFT} when the version is not a {@code DRAFT}; {@code
   *     409 VERSION_NOT_READY} while recognition is still in progress
   */
  @Transactional
  public MusicElementResponse updateMusicElement(
      UUID callerId, UUID elementId, MusicElementUpdateRequest request) {
    if (!request.hasAnyField()) {
      throw new IllegalArgumentException(
          "at least one of valuePayload, beatOffset or duration must be provided");
    }
    UUID versionId =
        elements
            .findVersionIdById(elementId)
            .orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
    lockAndRequireEditableDraft(callerId, versionId);

    MusicElement element =
        elements.findById(elementId).orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
    String serializedPayload =
        request.valuePayload() == null ? null : jsonPayloads.write(request.valuePayload());
    element.correct(request.beatOffset(), request.duration(), serializedPayload);
    elements.flush();
    return MusicElementResponse.of(element, jsonPayloads);
  }

  /**
   * Deletes a {@code SYMBOL} element from an editable {@code DRAFT} version ({@code AUTHOR(v)}).
   *
   * @throws DomainException {@code 409 NOT_DRAFT} when the version is not a {@code DRAFT}; {@code
   *     409 VERSION_NOT_READY} while recognition is still in progress; {@code 409 NOT_SYMBOL} when
   *     the target element is not a {@code SYMBOL}
   */
  @Transactional
  public void deleteMusicElement(UUID callerId, UUID elementId) {
    UUID versionId =
        elements
            .findVersionIdById(elementId)
            .orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
    lockAndRequireEditableDraft(callerId, versionId);

    MusicElement element =
        elements.findById(elementId).orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
    if (element.getElementType() != ElementType.SYMBOL) {
      throw new DomainException(ApiErrorCode.NOT_SYMBOL);
    }
    elements.delete(element);
    elements.flush();
  }

  private void lockAndRequireEditableDraft(UUID callerId, UUID versionId) {
    ScoreVersion version = scoreLock.acquireVersion(versionId);
    Score score =
        scores
            .findById(version.getScoreId())
            .orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
    scoreAccess.requireAuthor(callerId, version, score);
    if (!version.isDraft()) {
      throw new DomainException(ApiErrorCode.NOT_DRAFT);
    }
    if (readiness.readinessOf(version) == Readiness.RECOGNIZING) {
      throw new DomainException(ApiErrorCode.VERSION_NOT_READY);
    }
  }
}
