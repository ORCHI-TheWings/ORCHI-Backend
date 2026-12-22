package com.thewings.orchi.score.job;

import com.thewings.orchi.common.storage.PresignedDownload;
import com.thewings.orchi.jobs.JobStatus;
import com.thewings.orchi.jobs.JobType;
import com.thewings.orchi.jobs.ProcessingJob;
import io.swagger.v3.oas.annotations.media.Schema;
import java.net.URI;
import java.time.Instant;
import java.util.UUID;

/**
 * Schema {@code ProcessingJob}: an asynchronous processing job on a score version, with a fresh
 * presigned download URL when it is a completed {@code PDF_EXPORT} job whose artifact is retained.
 *
 * @param jobId the job
 * @param jobType kind of job
 * @param versionId target score version
 * @param status current lifecycle status
 * @param attempt number of worker attempts started so far
 * @param requestedBy requesting user ID, or {@code null} for system-initiated jobs
 * @param requestedAt submission timestamp in UTC
 * @param startedAt start timestamp of the current or last attempt in UTC, or {@code null}
 * @param finishedAt completion timestamp in UTC, or {@code null}
 * @param resultRef S3 artifact key or prefix, or {@code null}
 * @param errorCode failure error code, or {@code null}
 * @param workerVersion worker version string
 * @param downloadUrl presigned GET URL for completed {@code PDF_EXPORT} with {@code resultRef}, or
 *     {@code null}
 * @param downloadUrlExpiresAt download URL expiration timestamp in UTC, or {@code null}
 */
@Schema(name = "ProcessingJob")
public record ProcessingJobResponse(
    UUID jobId,
    JobType jobType,
    UUID versionId,
    JobStatus status,
    int attempt,
    UUID requestedBy,
    Instant requestedAt,
    Instant startedAt,
    Instant finishedAt,
    String resultRef,
    String errorCode,
    String workerVersion,
    URI downloadUrl,
    Instant downloadUrlExpiresAt) {

  /** Builds a response from {@code job} and an optional presigned {@code download} URL. */
  public static ProcessingJobResponse of(ProcessingJob job, PresignedDownload download) {
    return new ProcessingJobResponse(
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
        job.getWorkerVersion(),
        download == null ? null : download.url(),
        download == null ? null : download.expiresAt());
  }
}
