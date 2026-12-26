package com.thewings.orci.score;

import com.thewings.orci.common.error.ApiErrorCode;
import com.thewings.orci.common.error.DatabaseConstraints;
import com.thewings.orci.common.error.DomainException;
import com.thewings.orci.common.error.HttpProblem;
import com.thewings.orci.score.access.ScoreAccess;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Part operations ({@code /score-parts} and the parts of a score).
 *
 * <p>A part follows the permissions of its score ({@link ScoreAccess}). The parts of one score have
 * different names. Parts are listed oldest first and cannot be deleted.
 */
@Service
public class ScorePartService {

  /** One part per name in a score. */
  private static final String NAME_CONSTRAINT = "uk_score_part_score_name";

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
   *     instrument; {@code 409 PART_NAME_DUPLICATED} when the score has a part with this name, also
   *     when a concurrent request took it first
   */
  @Transactional
  public ScorePartResponse createScorePart(
      UUID callerId, UUID scoreId, ScorePartCreateRequest request) {
    scoreAccess.requireManager(callerId, findScore(scoreId));
    requireInstrument(request.instrumentId());
    requireUnusedName(scoreId, request.partName());
    ScorePart part = new ScorePart(scoreId, request.instrumentId(), request.partName());
    return ScorePartResponse.of(saveWithUniqueName(part));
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
   *     instrument; {@code 409 PART_NAME_DUPLICATED} when another part of the score has this name,
   *     also when a concurrent request took it first
   */
  @Transactional
  public ScorePartResponse updateScorePart(
      UUID callerId, UUID scorePartId, ScorePartUpdateRequest request) {
    ScorePart part =
        parts
            .findByIdForUpdate(scorePartId)
            .orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
    scoreAccess.requireManager(callerId, findScore(part.getScoreId()));
    if (request.isInstrumentIdPresent()) {
      requireInstrument(request.getInstrumentId());
      part.changeInstrument(request.getInstrumentId());
    }
    String newName = request.getPartName();
    if (newName != null && !newName.equals(part.getPartName())) {
      requireUnusedName(part.getScoreId(), newName);
      part.rename(newName);
    }
    return ScorePartResponse.of(saveWithUniqueName(part));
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

  /** Rejects a name that a part of the score already has. */
  private void requireUnusedName(UUID scoreId, String partName) {
    if (parts.existsByScoreIdAndPartName(scoreId, partName)) {
      throw new DomainException(ApiErrorCode.PART_NAME_DUPLICATED);
    }
  }

  /**
   * Writes the part at once instead of at commit, so that a name taken after {@link
   * #requireUnusedName} is still reported as the same conflict.
   */
  private ScorePart saveWithUniqueName(ScorePart part) {
    try {
      return parts.saveAndFlush(part);
    } catch (DataIntegrityViolationException exception) {
      if (DatabaseConstraints.violated(exception, NAME_CONSTRAINT)) {
        throw new DomainException(ApiErrorCode.PART_NAME_DUPLICATED);
      }
      throw exception;
    }
  }
}
