package com.thewings.orchi.score.spi;

import java.util.UUID;

/**
 * Answers the {@code HISTORY} permission of the score operations: whether the user's own practice
 * sessions refer to a version.
 *
 * <p>Implemented by the {@code practice} package. The score package receives it through an {@code
 * ObjectProvider}; while no implementation exists, nobody has a practice history. {@code HISTORY}
 * grants reading only, also after the owning group was discarded or the user left it.
 */
public interface PracticeHistoryLookup {

  /** Reports whether a practice session of {@code userId} refers to {@code versionId}. */
  boolean hasSessionOnVersion(UUID userId, UUID versionId);

  /**
   * Reports whether a practice session of {@code userId} refers to a version of {@code scoreId}.
   */
  boolean hasSessionOnScore(UUID userId, UUID scoreId);
}
