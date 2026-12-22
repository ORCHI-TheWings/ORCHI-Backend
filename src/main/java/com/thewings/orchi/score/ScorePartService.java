package com.thewings.orchi.score;

import com.thewings.orchi.common.error.ApiErrorCode;
import com.thewings.orchi.common.error.DomainException;
import com.thewings.orchi.common.error.HttpProblem;
import com.thewings.orchi.score.access.ScoreAccess;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Part operations ({@code /score-parts} and the parts of a score).
 *
 * <p>A part follows the permissions of its score ({@link ScoreAccess}). Parts are listed oldest
 * first and cannot be deleted.
 */
@Service
public class ScorePartService {

  private final ScorePartRepository parts;
  private final ScoreRepository scores;
  private final InstrumentRepository instruments;
  private final ScoreAccess scoreAccess;

  ScorePartService(
      ScorePartRepository parts,
      ScoreRepository scores,
      InstrumentRepository instruments,
      ScoreAccess scoreAccess) {
    this.parts = parts;
    this.scores = scores;
    this.instruments = instruments;
    this.scoreAccess = scoreAccess;
  }

  /** Returns every part of the score, as an array ({@code VIEWER(소유 그룹) ∨ HISTORY}). */
  @Transactional(readOnly = true)
  public List<ScorePartResponse> listScoreParts(UUID callerId, UUID scoreId) {
    scoreAccess.requireVisible(callerId, findScore(scoreId));
    return parts.findByScoreIdOrderByIdAsc(scoreId).stream().map(ScorePartResponse::of).toList();
  }

  /**
   * Adds a part to the score ({@code MANAGER(소유 그룹)}, {@code addPart(part_name, instrument?)}).
   *
   * @throws DomainException {@code 400 INVALID_REFERENCE} when {@code instrumentId} is not a seeded
   *     instrument
   */
  @Transactional
  public ScorePartResponse createScorePart(
      UUID callerId, UUID scoreId, ScorePartCreateRequest request) {
    scoreAccess.requireManager(callerId, findScore(scoreId));
    requireInstrument(request.instrumentId());
    ScorePart part = parts.save(new ScorePart(scoreId, request.instrumentId(), request.partName()));
    return ScorePartResponse.of(part);
  }

  /** Returns the part ({@code VIEWER(소유 그룹) ∨ HISTORY}). */
  @Transactional(readOnly = true)
  public ScorePartResponse getScorePart(UUID callerId, UUID scorePartId) {
    ScorePart part =
        parts.findById(scorePartId).orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
    scoreAccess.requireVisible(callerId, findScore(part.getScoreId()));
    return ScorePartResponse.of(part);
  }

  /**
   * Changes the part name and the instrument ({@code MANAGER(소유 그룹)}). An explicit {@code
   * instrumentId: null} removes the instrument. The part row is locked first, so concurrent changes
   * of different fields are all kept.
   *
   * @throws DomainException {@code 400 INVALID_REFERENCE} when {@code instrumentId} is not a seeded
   *     instrument
   */
  @Transactional
  public ScorePartResponse updateScorePart(
      UUID callerId, UUID scorePartId, ScorePartUpdateRequest request) {
    ScorePart part =
        parts
            .findByIdForUpdate(scorePartId)
            .orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
    scoreAccess.requireManager(callerId, findScore(part.getScoreId()));
    if (request.getPartName() != null) {
      part.rename(request.getPartName());
    }
    if (request.isInstrumentIdPresent()) {
      requireInstrument(request.getInstrumentId());
      part.changeInstrument(request.getInstrumentId());
    }
    return ScorePartResponse.of(part);
  }

  private Score findScore(UUID scoreId) {
    return scores.findById(scoreId).orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
  }

  /** Rejects an instrument ID that is not seeded; {@code null} (no instrument) is accepted. */
  private void requireInstrument(UUID instrumentId) {
    if (instrumentId != null && !instruments.existsById(instrumentId)) {
      throw new DomainException(ApiErrorCode.INVALID_REFERENCE);
    }
  }
}
