package com.thewings.orci.jobs;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Job retry, timeout and outbox dispatch settings, {@code orci.jobs.*}.
 *
 * @param maxAttempts maximum number of worker attempts before a retryable failure becomes terminal
 *     (bounded to {@code 1..3} to match {@code ck_processing_job_attempt})
 * @param retryDelays delivery delays for retry attempts (index 0 for attempt 2, index 1 for attempt
 *     3)
 * @param recognitionTimeout maximum time a {@code RUNNING} job may run before watchdog timeout
 * @param dispatchWaitLimit maximum time a {@code QUEUED} job may wait after outbox publication
 *     before redispatch
 * @param dispatchTypes job types that write outbox rows and are monitored by the watchdog
 */
@Validated
@ConfigurationProperties("orci.jobs")
public record JobsProperties(
    @Min(1) @Max(3) int maxAttempts,
    @NotNull List<Duration> retryDelays,
    @NotNull Duration recognitionTimeout,
    @NotNull Duration dispatchWaitLimit,
    @NotNull Set<JobType> dispatchTypes) {

  /** Defensive immutable copies of collections. */
  public JobsProperties {
    retryDelays = retryDelays == null ? List.of() : List.copyOf(retryDelays);
    dispatchTypes = dispatchTypes == null ? Set.of() : Set.copyOf(dispatchTypes);
  }
}
