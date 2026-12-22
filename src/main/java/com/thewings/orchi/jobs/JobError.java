package com.thewings.orchi.jobs;

/**
 * Failure details carried by a {@link JobEventType#FAILED} event.
 *
 * @param code machine-readable error code recorded in {@link ProcessingJob#getErrorCode()}
 * @param retryable whether the backend may retry the job if attempts remain
 */
public record JobError(String code, boolean retryable) {

  /** Validates that {@code code} is non-blank. */
  public JobError {
    if (code == null || code.isBlank()) {
      throw new IllegalArgumentException("code must not be blank");
    }
  }
}
