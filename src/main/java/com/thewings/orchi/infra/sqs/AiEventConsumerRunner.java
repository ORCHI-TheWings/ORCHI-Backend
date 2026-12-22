package com.thewings.orchi.infra.sqs;

import com.thewings.orchi.jobs.transport.JobEventConsumer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongConsumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

/**
 * Runs {@link JobEventConsumer#pollOnce()} in a dedicated single thread while the application
 * context is running and {@code orchi.ai.enabled=true}, stopping cleanly on shutdown.
 *
 * <p>Recoverable {@link RuntimeException}s are retried with exponential backoff starting at 0.5 s
 * and doubling up to 30 s, resetting to 0.5 s on the next successful poll. During a consecutive
 * failure streak only the first failure logs a stack trace; subsequent failures emit at most one
 * summary warning every 60 s, followed by an info log upon recovery. Fatal {@link Error}s or
 * unexpected {@link Throwable}s are logged, transition {@link #isRunning()} to {@code false}, and
 * exit the loop cleanly so health/lifecycle state reflects reality.
 */
public class AiEventConsumerRunner implements SmartLifecycle {

  private static final Logger LOG = LoggerFactory.getLogger(AiEventConsumerRunner.class);
  private static final long INITIAL_BACKOFF_MILLIS = 500L;
  private static final long MAX_BACKOFF_MILLIS = 30_000L;
  private static final Duration SUMMARY_LOG_INTERVAL = Duration.ofSeconds(60);
  private static final long SHUTDOWN_JOIN_MILLIS = 5_000L;

  private final JobEventConsumer consumer;
  private final LongConsumer sleeper;
  private final Clock clock;
  private final AtomicBoolean running = new AtomicBoolean(false);
  private volatile Thread workerThread;

  /** Creates a lifecycle-managed event consumer loop. */
  public AiEventConsumerRunner(JobEventConsumer consumer) {
    this(consumer, AiEventConsumerRunner::defaultSleep, Clock.systemUTC());
  }

  AiEventConsumerRunner(JobEventConsumer consumer, LongConsumer sleeper, Clock clock) {
    this.consumer = Objects.requireNonNull(consumer, "consumer");
    this.sleeper = Objects.requireNonNull(sleeper, "sleeper");
    this.clock = Objects.requireNonNull(clock, "clock");
  }

  @Override
  public void start() {
    if (!running.compareAndSet(false, true)) {
      return;
    }
    Thread thread = new Thread(this::runLoop, "orchi-ai-event-consumer");
    thread.setDaemon(true);
    this.workerThread = thread;
    thread.start();
  }

  @Override
  public void stop() {
    if (!running.compareAndSet(true, false)) {
      return;
    }
    Thread thread = this.workerThread;
    this.workerThread = null;
    if (thread != null) {
      thread.interrupt();
      try {
        thread.join(SHUTDOWN_JOIN_MILLIS);
      } catch (InterruptedException exception) {
        Thread.currentThread().interrupt();
      }
    }
  }

  @Override
  public boolean isRunning() {
    return running.get();
  }

  private void runLoop() {
    long backoffMillis = INITIAL_BACKOFF_MILLIS;
    long consecutiveFailures = 0L;
    Instant lastWarnAt = null;
    try {
      while (running.get() && !Thread.currentThread().isInterrupted()) {
        try {
          consumer.pollOnce();
          if (!running.get() || Thread.currentThread().isInterrupted()) {
            break;
          }
          if (consecutiveFailures > 0) {
            LOG.info("AI event consumer recovered after {} failures", consecutiveFailures);
            consecutiveFailures = 0L;
            lastWarnAt = null;
          }
          backoffMillis = INITIAL_BACKOFF_MILLIS;
        } catch (RuntimeException exception) {
          if (!running.get() || Thread.currentThread().isInterrupted()) {
            break;
          }
          consecutiveFailures++;
          Instant now = clock.instant();
          if (consecutiveFailures == 1L) {
            LOG.warn(
                "AI event consumer poll failed; retrying after {} ms backoff",
                backoffMillis,
                exception);
            lastWarnAt = now;
          } else if (Duration.between(lastWarnAt, now).compareTo(SUMMARY_LOG_INTERVAL) >= 0) {
            String message =
                exception.getMessage() != null
                    ? exception.getMessage()
                    : exception.getClass().getSimpleName();
            LOG.warn(
                "AI event consumer poll still failing: {} consecutive failures; last: {}",
                consecutiveFailures,
                message);
            lastWarnAt = now;
          }
          sleeper.accept(backoffMillis);
          backoffMillis = Math.min(backoffMillis * 2L, MAX_BACKOFF_MILLIS);
        } catch (Error error) {
          LOG.error("Fatal error in event consumer loop; stopping runner", error);
          running.set(false);
          break;
        } catch (Throwable throwable) {
          LOG.error("Unexpected throwable in event consumer loop; stopping runner", throwable);
          running.set(false);
          break;
        }
      }
    } finally {
      running.set(false);
    }
  }

  private static void defaultSleep(long millis) {
    try {
      Thread.sleep(millis);
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
    }
  }
}
