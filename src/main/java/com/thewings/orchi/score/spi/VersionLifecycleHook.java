package com.thewings.orchi.score.spi;

import java.util.UUID;

/**
 * Takes part in score version lifecycle transitions, inside the transaction of the operation and
 * while the owning score is locked.
 *
 * <p>Implemented by packages that hold version-scoped data, such as {@code notation} (copying
 * measures and elements on derivation, carrying over private annotations on publish). The score
 * package receives all implementations through an {@code ObjectProvider}, so none is required.
 */
public interface VersionLifecycleHook {

  /**
   * Called after a derived draft version and its copied {@code ScoreFile} rows are flushed.
   *
   * @param baseVersionId the active version from which the draft was derived
   * @param derivedVersionId the newly created draft version
   */
  default void onDerived(UUID baseVersionId, UUID derivedVersionId) {}

  /**
   * Called after {@code publishedVersionId} has been flushed as {@code ACTIVE} (and any previous
   * active version flushed as {@code SUPERSEDED}).
   *
   * @param previousActiveVersionIdOrNull the version that was superseded, or {@code null} on first
   *     publish
   * @param publishedVersionId the newly active version
   */
  default void onPublished(UUID previousActiveVersionIdOrNull, UUID publishedVersionId) {}
}
