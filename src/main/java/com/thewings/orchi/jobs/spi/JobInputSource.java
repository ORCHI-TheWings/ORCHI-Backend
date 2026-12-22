package com.thewings.orchi.jobs.spi;

import com.thewings.orchi.jobs.JobType;
import java.util.Map;
import java.util.UUID;

/**
 * Supplies job-type-specific fields merged into {@code JobRequest.payload} when publishing an
 * outbox entry to the AI worker queue (Contracts C7, AI integration specification section 5.1).
 */
public interface JobInputSource {

  /** Returns the job type this input source serves. */
  JobType type();

  /**
   * Builds the type-specific payload entries for {@code versionId} (for example {@code sources[]}
   * for {@link JobType#RECOGNITION}).
   *
   * @param versionId target score version
   * @return payload fields to include under {@code JobRequest.payload}
   */
  Map<String, Object> input(UUID versionId);
}
