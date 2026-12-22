package com.thewings.orchi.ops;

import com.thewings.orchi.common.retention.PurgeStep;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Orchestrates all {@link PurgeStep} beans in ascending {@link PurgeStep#order()} to hard-delete
 * data whose retention clock passed {@code orchi.retention.period} (default {@code 14d}).
 *
 * <p>Acquires a PostgreSQL advisory lock ({@link #ADVISORY_LOCK_KEY}) so only one instance runs
 * cleanup at a time. If an individual {@link PurgeStep} throws a {@link RuntimeException}, the
 * failure is logged at {@code ERROR} with the step name and execution continues with the remaining
 * steps in order.
 */
@Component
public class RetentionCleanupJob {

  /** Distinct PostgreSQL advisory lock key for retention cleanup. */
  public static final long ADVISORY_LOCK_KEY = 0x4F524349_00000002L;

  private static final Logger LOG = LoggerFactory.getLogger(RetentionCleanupJob.class);

  private final List<PurgeStep> steps;
  private final RetentionProperties retentionProperties;
  private final Clock clock;
  private final PgAdvisoryLock advisoryLock;

  /** Creates a retention cleanup job running {@code steps} in ascending order. */
  public RetentionCleanupJob(
      List<PurgeStep> steps,
      RetentionProperties retentionProperties,
      Clock clock,
      PgAdvisoryLock advisoryLock) {
    Objects.requireNonNull(steps, "steps");
    this.steps =
        steps.stream()
            .sorted(
                Comparator.comparingInt(PurgeStep::order)
                    .thenComparing(step -> step.getClass().getName()))
            .toList();
    this.retentionProperties = Objects.requireNonNull(retentionProperties, "retentionProperties");
    this.clock = Objects.requireNonNull(clock, "clock");
    this.advisoryLock = Objects.requireNonNull(advisoryLock, "advisoryLock");
  }

  /**
   * Runs every {@link PurgeStep} using {@code clock.instant().minus(orchi.retention.period)} while
   * holding {@link #ADVISORY_LOCK_KEY}, skipping if another instance already holds the lock.
   */
  public void runOnce() {
    purge(clock.instant().minus(retentionProperties.period()));
  }

  /**
   * Runs every {@link PurgeStep} in ascending order with the explicit {@code cutoff} while holding
   * {@link #ADVISORY_LOCK_KEY}, skipping if another instance already holds the lock.
   */
  public void purge(Instant cutoff) {
    Objects.requireNonNull(cutoff, "cutoff");
    advisoryLock.runIfAcquired(ADVISORY_LOCK_KEY, "retention-cleanup", () -> executeSteps(cutoff));
  }

  private void executeSteps(Instant cutoff) {
    int failures = 0;
    for (PurgeStep step : steps) {
      String stepName = stepNameOf(step);
      try {
        step.purge(cutoff);
      } catch (RuntimeException exception) {
        failures++;
        LOG.error(
            "Retention purge step {} (order={}) failed; continuing with remaining steps",
            stepName,
            step.order(),
            exception);
      }
    }
    if (failures > 0) {
      LOG.error(
          "Retention cleanup completed with {} failed step(s) for cutoff {}", failures, cutoff);
    }
  }

  private static String stepNameOf(PurgeStep step) {
    String simpleName = step.getClass().getSimpleName();
    return simpleName.isEmpty() ? step.getClass().getName() : simpleName;
  }
}
