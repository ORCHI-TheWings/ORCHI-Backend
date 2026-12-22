package com.thewings.orchi.common.retention;

import java.time.Instant;

/**
 * One step of the retention cleanup job that purges records discarded or withdrawn before a cutoff.
 *
 * <p>Modules implement this interface to remove their own expired rows and stored objects. Steps
 * run in ascending {@link #order()} so dependent records are purged before their parents.
 */
public interface PurgeStep {

  /** Execution order of this step; lower values run first. */
  int order();

  /**
   * Purges expired data whose retention clock passed {@code cutoff}.
   *
   * @param cutoff records whose status changed at or before this instant are eligible for purge
   */
  void purge(Instant cutoff);
}
