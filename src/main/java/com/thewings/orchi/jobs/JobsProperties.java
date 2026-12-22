package com.thewings.orchi.jobs;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Job retry, timeout and outbox dispatch settings, {@code orchi.jobs.*}.
 *
 * @param maxAttempts maximum number of worker attempts before a retryable failure becomes terminal
 *     (bounded to {@code 1..3} to match {@code ck_processing_job_attempt})
 * @param retryDelays delivery delays for retry attempts (index 0 for attempt 2, index 1 for attempt
 *     3); every entry must be between {@code 0s} and {@code 900s} (SQS {@code DelaySeconds} limit)
 *     and at least {@code 1m} shorter than {@code dispatchWaitLimit}
 * @param recognitionTimeout maximum time a {@code RUNNING} job may run before watchdog timeout
 * @param dispatchWaitLimit maximum time a {@code QUEUED} job may wait after outbox publication
 *     before redispatch
 * @param dispatchTypes job types that write outbox rows and are monitored by the watchdog
 * @param clockSkewTolerance maximum allowed forward skew for worker-reported {@code startedAt}
 *     beyond the backend clock before clamping to the backend clock (default {@code 5m})
 */
@Validated
@ConfigurationProperties("orchi.jobs")
public record JobsProperties(
    @Min(1) @Max(3) int maxAttempts,
    @NotNull List<Duration> retryDelays,
    @NotNull Duration recognitionTimeout,
    @NotNull Duration dispatchWaitLimit,
    @NotNull Set<JobType> dispatchTypes,
    @DefaultValue("5m") @NotNull Duration clockSkewTolerance) {

  /** SQS {@code DelaySeconds} upper bound (AI integration specification section 6.4). */
  public static final Duration MAX_RETRY_DELAY = Duration.ofSeconds(900);

  /** Minimum headroom required between any retry delay and {@code dispatchWaitLimit}. */
  public static final Duration MIN_RETRY_WAIT_MARGIN = Duration.ofMinutes(1);

  /** Defensive immutable copies of collections. */
  public JobsProperties {
    retryDelays = retryDelays == null ? List.of() : List.copyOf(retryDelays);
    dispatchTypes = dispatchTypes == null ? Set.of() : Set.copyOf(dispatchTypes);
  }

  /**
   * Validates that every {@code retryDelays} entry is non-negative and within the 900-second SQS
   * {@code DelaySeconds} limit.
   */
  @AssertTrue(
      message = "every retryDelays entry must be between 0s and 900s (SQS DelaySeconds limit)")
  public boolean isRetryDelaysWithinSqsLimit() {
    if (retryDelays == null) {
      return true;
    }
    for (Duration delay : retryDelays) {
      if (delay == null || delay.isNegative() || delay.compareTo(MAX_RETRY_DELAY) > 0) {
        return false;
      }
    }
    return true;
  }

  /**
   * Validates that every {@code retryDelays} entry is at least 1 minute shorter than {@code
   * dispatchWaitLimit}, so the watchdog never redispatches a retry while it is still delayed in the
   * queue.
   */
  @AssertTrue(
      message = "every retryDelays entry must be at least 1m shorter than dispatchWaitLimit")
  public boolean isRetryDelaysShorterThanDispatchWaitLimit() {
    if (dispatchWaitLimit == null || retryDelays == null) {
      return true;
    }
    for (Duration delay : retryDelays) {
      if (delay == null || delay.plus(MIN_RETRY_WAIT_MARGIN).compareTo(dispatchWaitLimit) > 0) {
        return false;
      }
    }
    return true;
  }

  /** Validates that {@code recognitionTimeout} is strictly positive. */
  @AssertTrue(message = "recognitionTimeout must be positive")
  public boolean isRecognitionTimeoutPositive() {
    return recognitionTimeout == null
        || (!recognitionTimeout.isZero() && !recognitionTimeout.isNegative());
  }

  /** Validates that {@code dispatchWaitLimit} is strictly positive. */
  @AssertTrue(message = "dispatchWaitLimit must be positive")
  public boolean isDispatchWaitLimitPositive() {
    return dispatchWaitLimit == null
        || (!dispatchWaitLimit.isZero() && !dispatchWaitLimit.isNegative());
  }

  /** Validates that {@code clockSkewTolerance} is strictly positive. */
  @AssertTrue(message = "clockSkewTolerance must be positive")
  public boolean isClockSkewTolerancePositive() {
    return clockSkewTolerance == null
        || (!clockSkewTolerance.isZero() && !clockSkewTolerance.isNegative());
  }
}
