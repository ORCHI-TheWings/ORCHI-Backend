package com.thewings.orci.jobs;

import com.thewings.orci.common.id.Ids;
import com.thewings.orci.common.id.UuidEntity;
import jakarta.persistence.AttributeOverride;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Asynchronous job (recognition, accompaniment or PDF export) on a score version.
 *
 * <p>The job module depends only on the version ID, never on the score package's types.
 */
@Entity
@Table(name = "processing_job")
@AttributeOverride(name = "id", column = @Column(name = "job_id"))
public class ProcessingJob extends UuidEntity {

  /** {@code workerVersion} of a job that no worker has processed yet. */
  public static final String UNASSIGNED_WORKER_VERSION = "unassigned";

  @Enumerated(EnumType.STRING)
  @Column(name = "job_type", nullable = false)
  private JobType jobType;

  @Column(name = "version_id", nullable = false)
  private UUID versionId;

  @Enumerated(EnumType.STRING)
  @Column(name = "status", nullable = false)
  private JobStatus status;

  @Column(name = "attempt", nullable = false)
  private int attempt;

  @Column(name = "requested_by")
  private UUID requestedBy;

  @Column(name = "requested_at", nullable = false)
  private Instant requestedAt;

  @Column(name = "started_at")
  private Instant startedAt;

  @Column(name = "finished_at")
  private Instant finishedAt;

  @Column(name = "result_ref")
  private String resultRef;

  @Column(name = "error_code")
  private String errorCode;

  @Column(name = "worker_version", nullable = false)
  private String workerVersion;

  /** For JPA. */
  protected ProcessingJob() {}

  /**
   * Creates a queued job with no attempts.
   *
   * @param jobType kind of job
   * @param versionId target score version
   * @param requestedBy requesting user, or {@code null} for jobs the server requests itself
   * @param requestedAt request time
   */
  public ProcessingJob(JobType jobType, UUID versionId, UUID requestedBy, Instant requestedAt) {
    super(Ids.next());
    this.jobType = Objects.requireNonNull(jobType, "jobType");
    this.versionId = Objects.requireNonNull(versionId, "versionId");
    this.requestedBy = requestedBy;
    this.requestedAt = Objects.requireNonNull(requestedAt, "requestedAt");
    this.status = JobStatus.QUEUED;
    this.attempt = 0;
    this.workerVersion = UNASSIGNED_WORKER_VERSION;
  }

  public JobType getJobType() {
    return jobType;
  }

  public UUID getVersionId() {
    return versionId;
  }

  public JobStatus getStatus() {
    return status;
  }

  public int getAttempt() {
    return attempt;
  }

  public UUID getRequestedBy() {
    return requestedBy;
  }

  public Instant getRequestedAt() {
    return requestedAt;
  }

  public Instant getStartedAt() {
    return startedAt;
  }

  public Instant getFinishedAt() {
    return finishedAt;
  }

  public String getResultRef() {
    return resultRef;
  }

  public String getErrorCode() {
    return errorCode;
  }

  public String getWorkerVersion() {
    return workerVersion;
  }
}
