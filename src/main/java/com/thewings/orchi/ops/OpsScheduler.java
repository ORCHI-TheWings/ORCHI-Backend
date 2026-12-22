package com.thewings.orchi.ops;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

/**
 * Periodically executes {@link StaleSessionCleanupJob} (default initial delay 1 minute, interval 10
 * minutes) and {@link RetentionCleanupJob} (default initial delay 5 minutes, interval 24 hours) on
 * dedicated daemon threads.
 */
public class OpsScheduler implements SmartLifecycle {

  private static final Logger LOG = LoggerFactory.getLogger(OpsScheduler.class);
  private static final long SHUTDOWN_TIMEOUT_SECONDS = 5L;

  private final StaleSessionCleanupJob staleSessionCleanupJob;
  private final RetentionCleanupJob retentionCleanupJob;
  private final Duration staleSessionInitialDelay;
  private final Duration staleSessionInterval;
  private final Duration retentionInitialDelay;
  private final Duration retentionInterval;
  private final Function<String, ScheduledExecutorService> executorFactory;
  private final AtomicBoolean running = new AtomicBoolean(false);
  private volatile ScheduledExecutorService staleSessionExecutor;
  private volatile ScheduledExecutorService retentionExecutor;

  /** Creates a scheduler for the stale-session and retention cleanup jobs. */
  public OpsScheduler(
      StaleSessionCleanupJob staleSessionCleanupJob,
      RetentionCleanupJob retentionCleanupJob,
      Duration staleSessionInitialDelay,
      Duration staleSessionInterval,
      Duration retentionInitialDelay,
      Duration retentionInterval) {
    this(
        staleSessionCleanupJob,
        retentionCleanupJob,
        staleSessionInitialDelay,
        staleSessionInterval,
        retentionInitialDelay,
        retentionInterval,
        OpsScheduler::newDaemonScheduler);
  }

  OpsScheduler(
      StaleSessionCleanupJob staleSessionCleanupJob,
      RetentionCleanupJob retentionCleanupJob,
      Duration staleSessionInitialDelay,
      Duration staleSessionInterval,
      Duration retentionInitialDelay,
      Duration retentionInterval,
      Function<String, ScheduledExecutorService> executorFactory) {
    this.staleSessionCleanupJob =
        Objects.requireNonNull(staleSessionCleanupJob, "staleSessionCleanupJob");
    this.retentionCleanupJob = Objects.requireNonNull(retentionCleanupJob, "retentionCleanupJob");
    this.staleSessionInitialDelay =
        Objects.requireNonNull(staleSessionInitialDelay, "staleSessionInitialDelay");
    this.staleSessionInterval =
        Objects.requireNonNull(staleSessionInterval, "staleSessionInterval");
    this.retentionInitialDelay =
        Objects.requireNonNull(retentionInitialDelay, "retentionInitialDelay");
    this.retentionInterval = Objects.requireNonNull(retentionInterval, "retentionInterval");
    this.executorFactory = Objects.requireNonNull(executorFactory, "executorFactory");
  }

  @Override
  public void start() {
    if (!running.compareAndSet(false, true)) {
      return;
    }
    ScheduledExecutorService staleExec = executorFactory.apply("orchi-stale-session-cleanup");
    ScheduledExecutorService retentionExec = executorFactory.apply("orchi-retention-cleanup");
    this.staleSessionExecutor = staleExec;
    this.retentionExecutor = retentionExec;

    long staleInitialDelayMillis = Math.max(0L, staleSessionInitialDelay.toMillis());
    long staleDelayMillis = Math.max(1L, staleSessionInterval.toMillis());
    long retentionInitialDelayMillis = Math.max(0L, retentionInitialDelay.toMillis());
    long retentionDelayMillis = Math.max(1L, retentionInterval.toMillis());

    staleExec.scheduleWithFixedDelay(
        this::runStaleSessionCleanup,
        staleInitialDelayMillis,
        staleDelayMillis,
        TimeUnit.MILLISECONDS);
    retentionExec.scheduleWithFixedDelay(
        this::runRetentionCleanup,
        retentionInitialDelayMillis,
        retentionDelayMillis,
        TimeUnit.MILLISECONDS);
  }

  @Override
  public void stop() {
    if (!running.compareAndSet(true, false)) {
      return;
    }
    final ScheduledExecutorService staleExec = this.staleSessionExecutor;
    final ScheduledExecutorService retentionExec = this.retentionExecutor;
    this.staleSessionExecutor = null;
    this.retentionExecutor = null;
    shutdown(staleExec);
    shutdown(retentionExec);
  }

  @Override
  public boolean isRunning() {
    return running.get();
  }

  private void runStaleSessionCleanup() {
    if (!running.get()) {
      return;
    }
    try {
      staleSessionCleanupJob.runOnce();
    } catch (RuntimeException exception) {
      LOG.warn("Stale practice session cleanup failed", exception);
    }
  }

  private void runRetentionCleanup() {
    if (!running.get()) {
      return;
    }
    try {
      retentionCleanupJob.runOnce();
    } catch (RuntimeException exception) {
      LOG.warn("Retention cleanup failed", exception);
    }
  }

  private static ScheduledExecutorService newDaemonScheduler(String threadName) {
    return Executors.newSingleThreadScheduledExecutor(
        runnable -> {
          Thread thread = new Thread(runnable, threadName);
          thread.setDaemon(true);
          return thread;
        });
  }

  private static void shutdown(ScheduledExecutorService scheduler) {
    if (scheduler == null) {
      return;
    }
    scheduler.shutdownNow();
    try {
      scheduler.awaitTermination(SHUTDOWN_TIMEOUT_SECONDS, TimeUnit.SECONDS);
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
    }
  }
}
