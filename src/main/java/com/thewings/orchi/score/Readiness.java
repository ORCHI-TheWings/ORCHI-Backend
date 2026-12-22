package com.thewings.orchi.score;

/**
 * Computed practice readiness of a {@code DRAFT} or {@code ACTIVE} {@link ScoreVersion}.
 *
 * <p>{@code SUPERSEDED} and {@code DISCARDED} versions have {@code null} readiness.
 */
public enum Readiness {
  /** The version (or its base chain's root version) has a {@code QUEUED} or {@code RUNNING} job. */
  RECOGNIZING,
  /** Recognition has not produced any measures yet (or failed without measures). */
  READ_ONLY,
  /** Measures exist, and at least one element is {@code UNCERTAIN}. */
  NEEDS_REVIEW,
  /** Measures exist, and no element is {@code UNCERTAIN}. */
  READY
}
