package com.thewings.orci.score;

import com.thewings.orci.common.error.DomainException;
import com.thewings.orci.common.error.HttpProblem;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Serializes writes on a score and its versions by locking the {@link Score} row with {@code SELECT
 * ... FOR UPDATE}.
 *
 * <p>Version creation, saving edits (derivation and publishing included), discarding, file
 * registration, PDF job submission, and every write gated by version status ({@code DRAFT} or
 * {@code ACTIVE}) acquire this lock as the first statement in their transaction and read the state
 * they check only after holding the lock. Global lock order: user → root group → score.
 */
@Component
public class ScoreLock {

  private final ScoreRepository scores;
  private final ScoreVersionRepository versions;

  ScoreLock(ScoreRepository scores, ScoreVersionRepository versions) {
    this.scores = scores;
    this.versions = versions;
  }

  /**
   * Locks the score row until the transaction commits.
   *
   * @param scoreId the score to lock
   * @return the locked score
   * @throws DomainException {@code 404} when no score has this ID
   */
  public Score acquire(UUID scoreId) {
    return scores
        .findByIdForUpdate(scoreId)
        .orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
  }

  /**
   * Locks the score owning {@code versionId} and returns the version, read only after acquiring the
   * lock.
   *
   * @param versionId the version whose owning score to lock
   * @return the version read under the score lock
   * @throws DomainException {@code 404} when no version has this ID
   */
  public ScoreVersion acquireVersion(UUID versionId) {
    UUID scoreId =
        versions
            .findScoreIdById(versionId)
            .orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
    acquire(scoreId);
    return versions
        .findById(versionId)
        .orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
  }
}
