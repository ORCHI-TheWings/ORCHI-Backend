package com.thewings.orchi.jobs;

import com.thewings.orchi.common.id.Ids;
import java.time.Clock;
import java.time.Duration;
import java.util.Objects;
import org.springframework.stereotype.Component;

/**
 * Production {@link JobDispatcher} that records an unpublished row in {@code job_outbox} inside the
 * caller's transaction.
 *
 * <p>Only job types listed in {@code orchi.jobs.dispatch-types} produce outbox rows; other job
 * types remain {@code QUEUED} without an outbox entry.
 */
@Component
public class OutboxJobDispatcher implements JobDispatcher {

  private final JobOutboxRepository outbox;
  private final JobsProperties properties;
  private final Clock clock;

  /** Creates an outbox-backed dispatcher. */
  public OutboxJobDispatcher(JobOutboxRepository outbox, JobsProperties properties, Clock clock) {
    this.outbox = Objects.requireNonNull(outbox, "outbox");
    this.properties = Objects.requireNonNull(properties, "properties");
    this.clock = Objects.requireNonNull(clock, "clock");
  }

  @Override
  public void dispatch(JobView job, Duration delay) {
    Objects.requireNonNull(job, "job");
    Objects.requireNonNull(delay, "delay");
    if (!properties.dispatchTypes().contains(job.type())) {
      return;
    }
    int delaySeconds = Math.toIntExact(Math.max(0L, delay.toSeconds()));
    outbox.insert(Ids.next(), job.jobId(), job.attempt() + 1, delaySeconds, clock.instant());
  }
}
