package com.thewings.orchi.infra.sqs;

import com.thewings.orchi.jobs.JobService;
import java.time.Clock;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

/**
 * Periodically invokes {@link JobService#sweep(java.time.Instant)} while the application context is
 * running and {@code orchi.ai.enabled=true}.
 */
public class AiJobWatchdogScheduler implements SmartLifecycle {

  private static final Logger LOG = LoggerFactory.getLogger(AiJobWatchdogScheduler.class);
  private static final long SHUTDOWN_TIMEOUT_SECONDS = 5L;

  private final JobService jobService;
  private final Clock clock;
  private final Duration interval;
  private final AtomicBoolean running = new AtomicBoolean(false);
  private volatile ScheduledExecutorService executor;

  /** Creates a watchdog scheduler running every {@code interval}. */
  public AiJobWatchdogScheduler(JobService jobService, Clock clock, Duration interval) {
    this.jobService = Objects.requireNonNull(jobService, "jobService");
    this.clock = Objects.requireNonNull(clock, "clock");
    this.interval = Objects.requireNonNull(interval, "interval");
  }

  @Override
  public void start() {
    if (!running.compareAndSet(false, true)) {
      return;
    }
    ScheduledExecutorService scheduler =
        Executors.newSingleThreadScheduledExecutor(
            runnable -> {
              Thread thread = new Thread(runnable, "orchi-ai-job-watchdog");
              thread.setDaemon(true);
              return thread;
            });
    this.executor = scheduler;
    long delayMillis = Math.max(1L, interval.toMillis());
    scheduler.scheduleWithFixedDelay(this::tick, delayMillis, delayMillis, TimeUnit.MILLISECONDS);
  }

  @Override
  public void stop() {
    if (!running.compareAndSet(true, false)) {
      return;
    }
    ScheduledExecutorService scheduler = this.executor;
    this.executor = null;
    if (scheduler != null) {
      scheduler.shutdownNow();
      try {
        scheduler.awaitTermination(SHUTDOWN_TIMEOUT_SECONDS, TimeUnit.SECONDS);
      } catch (InterruptedException exception) {
        Thread.currentThread().interrupt();
      }
    }
  }

  @Override
  public boolean isRunning() {
    return running.get();
  }

  private void tick() {
    if (!running.get()) {
      return;
    }
    try {
      jobService.sweep(clock.instant());
    } catch (RuntimeException exception) {
      LOG.warn("Job watchdog sweep failed", exception);
    }
  }
}
