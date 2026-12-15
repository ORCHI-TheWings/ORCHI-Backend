package com.thewings.orci.jobs;

/** State of a {@code ProcessingJob}. "Needs review" is derived, not a status. */
public enum JobStatus {
  QUEUED,
  RUNNING,
  SUCCEEDED,
  FAILED
}
