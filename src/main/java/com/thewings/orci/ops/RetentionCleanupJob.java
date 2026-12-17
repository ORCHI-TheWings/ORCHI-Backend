package com.thewings.orci.ops;

import com.thewings.orci.common.retention.PurgeStep;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import org.springframework.stereotype.Component;

/**
 * Orchestrates all {@link PurgeStep} beans in ascending {@link PurgeStep#order()} to hard-delete
 * data whose retention clock passed {@code orci.retention.period} (default {@code 14d}).
 */
@Component
public class RetentionCleanupJob {

  private final List<PurgeStep> steps;
  private final RetentionProperties retentionProperties;
  private final Clock clock;

  /** Creates a retention cleanup job running {@code steps} in ascending order. */
  public RetentionCleanupJob(
      List<PurgeStep> steps, RetentionProperties retentionProperties, Clock clock) {
    Objects.requireNonNull(steps, "steps");
    this.steps =
        steps.stream()
            .sorted(
                Comparator.comparingInt(PurgeStep::order)
                    .thenComparing(step -> step.getClass().getName()))
            .toList();
    this.retentionProperties = Objects.requireNonNull(retentionProperties, "retentionProperties");
    this.clock = Objects.requireNonNull(clock, "clock");
  }

  /** Runs every {@link PurgeStep} using {@code clock.instant().minus(orci.retention.period)}. */
  public void runOnce() {
    purge(clock.instant().minus(retentionProperties.period()));
  }

  /** Runs every {@link PurgeStep} in order with the explicit {@code cutoff}. */
  public void purge(Instant cutoff) {
    Objects.requireNonNull(cutoff, "cutoff");
    for (PurgeStep step : steps) {
      step.purge(cutoff);
    }
  }
}
