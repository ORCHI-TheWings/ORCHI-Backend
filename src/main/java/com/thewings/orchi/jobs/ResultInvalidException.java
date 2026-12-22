package com.thewings.orchi.jobs;

/**
 * Thrown by a {@link JobResultHandler} when a worker's reported output fails validation.
 *
 * <p>{@link JobService} catches this exception and transitions the job to {@link JobStatus#FAILED}
 * with {@code errorCode = "result_invalid"} without retrying. Handlers must finish all validation
 * before writing any domain rows.
 */
public class ResultInvalidException extends RuntimeException {

  /** Creates an exception describing why the job output is invalid. */
  public ResultInvalidException(String message) {
    super(message);
  }

  /** Creates an exception with a message and underlying cause. */
  public ResultInvalidException(String message, Throwable cause) {
    super(message, cause);
  }
}
