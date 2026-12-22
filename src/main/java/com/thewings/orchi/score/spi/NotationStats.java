package com.thewings.orchi.score.spi;

import java.util.UUID;

/**
 * Provides measure and uncertain-element counts for computing {@code ScoreVersion.readiness} and
 * {@code uncertainElementCount}.
 *
 * <p>Implemented by the {@code notation} package. The score package receives it through an {@code
 * ObjectProvider}; while no implementation is registered, both counts default to zero.
 */
public interface NotationStats {

  /** Returns the number of {@code Measure} rows belonging to {@code versionId}. */
  long measureCount(UUID versionId);

  /**
   * Returns the number of {@code MusicElement} rows with {@code UNCERTAIN} recognition status
   * belonging to measures of {@code versionId}.
   */
  long uncertainCount(UUID versionId);
}
