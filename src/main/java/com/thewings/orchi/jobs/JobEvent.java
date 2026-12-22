package com.thewings.orchi.jobs;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Worker lifecycle event delivered to {@link JobService#onEvent(JobEvent)}.
 *
 * <p>Validates required fields per {@link JobEventType} at construction time (AI integration
 * specification section 5.2): {@code workerVersion} and {@code startedAt} are required on every
 * event, {@code FAILED} events require {@code error} (and no {@code result}), {@code SUCCEEDED}
 * events require {@code result} (and no {@code error}), and {@code STARTED} events carry neither.
 *
 * @param jobId target job identifier
 * @param jobType expected job type
 * @param versionId target score version
 * @param attempt 1-based attempt number reported by the worker
 * @param eventType event kind ({@code STARTED}, {@code SUCCEEDED}, {@code FAILED})
 * @param workerVersion non-blank worker version string
 * @param startedAt timestamp when the worker started this attempt
 * @param occurredAt timestamp when the worker produced the event
 * @param result type-specific result payload (required on {@code SUCCEEDED}, {@code null}
 *     otherwise)
 * @param error failure details (required on {@code FAILED}, {@code null} otherwise)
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

  /** Validates mandatory fields and {@code eventType}-specific payload requirements. */
  public JobEvent {
    if (jobId == null) {
      throw new IllegalArgumentException("jobId must not be null");
    }
    if (jobType == null) {
      throw new IllegalArgumentException("jobType must not be null");
    }
    if (versionId == null) {
      throw new IllegalArgumentException("versionId must not be null");
    }
    if (attempt < 1) {
      throw new IllegalArgumentException("attempt must be >= 1");
    }
    if (eventType == null) {
      throw new IllegalArgumentException("eventType must not be null");
    }
    if (workerVersion == null || workerVersion.isBlank()) {
      throw new IllegalArgumentException("workerVersion must not be blank");
    }
    if (startedAt == null) {
      throw new IllegalArgumentException("startedAt must not be null");
    }
    switch (eventType) {
      case STARTED -> {
        if (result != null) {
          throw new IllegalArgumentException("STARTED event must not carry result");
        }
        if (error != null) {
          throw new IllegalArgumentException("STARTED event must not carry error");
        }
      }
      case SUCCEEDED -> {
        if (result == null) {
          throw new IllegalArgumentException("SUCCEEDED event requires result");
        }
        if (error != null) {
          throw new IllegalArgumentException("SUCCEEDED event must not carry error");
        }
      }
      case FAILED -> {
        if (error == null) {
          throw new IllegalArgumentException("FAILED event requires error");
        }
        if (result != null) {
          throw new IllegalArgumentException("FAILED event must not carry result");
        }
      }
      default -> throw new IllegalArgumentException("Unsupported eventType: " + eventType);
    }
  }
}
