package com.thewings.orchi.jobs;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Read-only snapshot of a {@link ProcessingJob} row passed to dispatchers and result handlers.
 *
 * @param jobId job identifier
 * @param type job kind
 * @param versionId target score version
 * @param status current job status
 * @param attempt number of worker attempts started so far
 * @param requestedBy requesting user, or {@code null} for system-initiated jobs
 * @param requestedAt submission timestamp
 * @param startedAt start timestamp of the current or last attempt, or {@code null}
 * @param finishedAt completion timestamp, or {@code null}
 * @param resultRef object storage key or prefix of the result, or {@code null}
 * @param errorCode failure error code, or {@code null}
 * @param workerVersion worker version string
 */
public record JobView(
    UUID jobId,
    JobType type,
    UUID versionId,
    JobStatus status,
    int attempt,
    UUID requestedBy,
    Instant requestedAt,
    Instant startedAt,
    Instant finishedAt,
    String resultRef,
    String errorCode,
    String workerVersion) {

  /** Creates a read-only view of {@code job}. */
  public static JobView of(ProcessingJob job) {
    Objects.requireNonNull(job, "job");
    return new JobView(
        job.getId(),
        job.getJobType(),
        job.getVersionId(),
        job.getStatus(),
        job.getAttempt(),
        job.getRequestedBy(),
        job.getRequestedAt(),
        job.getStartedAt(),
        job.getFinishedAt(),
        job.getResultRef(),
        job.getErrorCode(),
        job.getWorkerVersion());
  }
}
