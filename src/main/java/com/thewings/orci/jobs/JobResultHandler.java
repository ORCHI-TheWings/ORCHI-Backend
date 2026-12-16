package com.thewings.orci.jobs;

/**
 * Domain callback invoked by {@link JobService} when a job of {@link #handles()} finishes.
 *
 * <p>Implementations must finish all validation before writing any persistent data, and throw
 * {@link ResultInvalidException} on invalid output so {@link JobService} can record {@code FAILED}
 * with {@code errorCode = "result_invalid"} in the same transaction.
 */
public interface JobResultHandler {

  /** The {@link JobType} this handler processes. */
  JobType handles();

  /**
   * Applies the output of a succeeded job within the job's completion transaction.
   *
   * @param job read-only snapshot of the job being completed
   * @param outcome reported result metadata and payload
   * @throws ResultInvalidException if the output is invalid and the job should fail permanently
   */
  void apply(JobView job, JobOutcome outcome);

  /**
   * Called in the same transaction when a job of {@link #handles()} reaches a terminal {@link
   * JobStatus#FAILED} state.
   *
   * @param job read-only snapshot of the failed job
   * @param errorCode terminal error code recorded on the job
   */
  default void onFailed(JobView job, String errorCode) {}
}
