package com.thewings.orchi.jobs;

/** Outcome of processing a {@link JobEvent} via {@link JobService#onEvent(JobEvent)}. */
public enum EventResult {
  /** The event matched the job state and attempt rules and was applied. */
  APPLIED,
  /** The event was stale, duplicate or for a terminal job and was ignored. */
  IGNORED,
  /** No {@link ProcessingJob} exists with the event's {@code jobId}. */
  UNKNOWN_JOB
}
