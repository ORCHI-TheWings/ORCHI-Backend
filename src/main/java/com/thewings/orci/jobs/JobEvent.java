package com.thewings.orci.jobs;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Worker lifecycle event delivered to {@link JobService#onEvent(JobEvent)}.
 *
 * @param jobId target job identifier
 * @param jobType expected job type
 * @param versionId target score version
 * @param attempt 1-based attempt number reported by the worker
 * @param eventType event kind ({@code STARTED}, {@code SUCCEEDED}, {@code FAILED})
 * @param workerVersion worker version string
 * @param startedAt timestamp when the worker started this attempt
 * @param occurredAt timestamp when the worker produced the event
 * @param result type-specific result payload (present on {@code SUCCEEDED})
 * @param error failure details (present on {@code FAILED})
 */
public record JobEvent(
    UUID jobId,
    JobType jobType,
    UUID versionId,
    int attempt,
    JobEventType eventType,
    String workerVersion,
    Instant startedAt,
    Instant occurredAt,
    Map<String, Object> result,
    JobError error) {

  /** Validates mandatory event fields. */
  public JobEvent {
    Objects.requireNonNull(jobId, "jobId");
    Objects.requireNonNull(eventType, "eventType");
  }
}
