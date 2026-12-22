package com.thewings.orchi.notation;

import com.thewings.orchi.common.error.ApiErrorCode;
import com.thewings.orchi.common.error.DomainException;
import com.thewings.orchi.common.error.HttpProblem;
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
 * Measure read and exclude/include operations ({@code /score-versions/{versionId}/measures} and
 * {@code /measures/{measureId}}).
 *
 * <p>Mutating operations acquire {@link ScoreLock} before loading mutable state so that concurrent
 * publishing cannot race with draft edits.
 */
@Service
public class MeasureService {

  private final MeasureRepository measures;
  private final ScoreRepository scores;
  private final ScoreLock scoreLock;
  private final ScoreAccess scoreAccess;

  MeasureService(
      MeasureRepository measures,
      ScoreRepository scores,
      ScoreLock scoreLock,
      ScoreAccess scoreAccess) {
    this.measures = measures;
    this.scores = scores;
    this.scoreLock = scoreLock;
    this.scoreAccess = scoreAccess;
  }

  /**
   * Lists all measures of {@code versionId}, optionally filtered by {@code scorePartId}, ordered by
   * {@code playOrder} ascending ({@code VERSION_VIEWER(v)}).
   */
  @Transactional(readOnly = true)
  public List<MeasureResponse> listMeasures(UUID callerId, UUID versionId, UUID scorePartId) {
    scoreAccess.requireVersionViewer(callerId, versionId);
    List<Measure> found =
        scorePartId == null
            ? measures.findByVersionIdOrderByPlayOrderAscScorePartIdAscIdAsc(versionId)
            : measures.findByVersionIdAndScorePartIdOrderByPlayOrderAscIdAsc(
                versionId, scorePartId);
    return found.stream().map(MeasureResponse::of).toList();
  }

  /** Returns one measure ({@code VERSION_VIEWER(v)}). */
  @Transactional(readOnly = true)
  public MeasureResponse getMeasure(UUID callerId, UUID measureId) {
    Measure measure =
        measures.findById(measureId).orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
    scoreAccess.requireVersionViewer(callerId, measure.getVersionId());
    return MeasureResponse.of(measure);
  }

  /**
   * Excludes {@code measureId} from default practice playback ({@code AUTHOR(v)}).
   *
   * @throws DomainException {@code 409 NOT_DRAFT} when the owning version is not a {@code DRAFT}
   */
  @Transactional
  public MeasureResponse excludeMeasure(UUID callerId, UUID measureId) {
    return setExcluded(callerId, measureId, true);
  }

  /**
   * Includes {@code measureId} back into default practice playback ({@code AUTHOR(v)}).
   *
   * @throws DomainException {@code 409 NOT_DRAFT} when the owning version is not a {@code DRAFT}
   */
  @Transactional
  public MeasureResponse includeMeasure(UUID callerId, UUID measureId) {
    return setExcluded(callerId, measureId, false);
  }

  private MeasureResponse setExcluded(UUID callerId, UUID measureId, boolean excluded) {
    UUID versionId =
        measures
            .findVersionIdById(measureId)
            .orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
    ScoreVersion version = scoreLock.acquireVersion(versionId);
    Score score =
        scores
            .findById(version.getScoreId())
            .orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
    scoreAccess.requireAuthor(callerId, version, score);
    if (!version.isDraft()) {
      throw new DomainException(ApiErrorCode.NOT_DRAFT);
    }

    Measure measure =
        measures.findById(measureId).orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
    if (excluded) {
      measure.exclude();
    } else {
      measure.include();
    }
    measures.flush();
    return MeasureResponse.of(measure);
  }
}
