package com.thewings.orchi.jobs;

/**
 * Domain callback invoked by {@link JobService} when a job of {@link #handles()} finishes.
 *
 * <p>Implementations run inside {@link JobService}'s transaction, must finish all validation before
 * writing any persistent data, and throw {@link ResultInvalidException} on invalid output so {@link
 * JobService} can record {@code FAILED} with {@code errorCode = "result_invalid"} in the same
 * transaction.
 *
 * <p>Transaction contract: do not annotate implementations or {@link #apply} with
 * {@code @Transactional} (or, if {@code @Transactional} is required, configure {@code noRollbackFor
 * = ResultInvalidException.class}). Throwing {@link ResultInvalidException} out of a {@code
 * REQUIRED} transactional proxy marks the outer transaction rollback-only and prevents {@link
 * JobService} from committing the {@code FAILED} ({@code result_invalid}) record.
 */
public interface JobResultHandler {

  /** The {@link JobType} this handler processes. */
  JobType handles();

  /**
   * Applies the output of a succeeded job within the job's completion transaction.
   *
   * <p>Must not start a rollback-marking {@code @Transactional} boundary around {@link
   * ResultInvalidException}; see class Javadoc.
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
