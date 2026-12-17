package com.thewings.orci.infra.sqs;

import com.thewings.orci.jobs.transport.JobEventConsumer;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

/**
 * Runs {@link JobEventConsumer#pollOnce()} in a dedicated single thread while the application
 * context is running and {@code orci.ai.enabled=true}, stopping cleanly on shutdown.
 *
 * <p>Recoverable {@link RuntimeException}s are logged and retried after a brief backoff. Fatal
 * {@link Error}s or unexpected {@link Throwable}s are logged, transition {@link #isRunning()} to
 * {@code false}, and exit the loop cleanly so health/lifecycle state reflects reality.
 */
public class AiEventConsumerRunner implements SmartLifecycle {

  private static final Logger LOG = LoggerFactory.getLogger(AiEventConsumerRunner.class);
  private static final long ERROR_BACKOFF_MILLIS = 500L;
  private static final long SHUTDOWN_JOIN_MILLIS = 5_000L;

  private final JobEventConsumer consumer;
  private final AtomicBoolean running = new AtomicBoolean(false);
  private volatile Thread workerThread;

  /** Creates a lifecycle-managed event consumer loop. */
  public AiEventConsumerRunner(JobEventConsumer consumer) {
    this.consumer = Objects.requireNonNull(consumer, "consumer");
  }

  @Override
  public void start() {
    if (!running.compareAndSet(false, true)) {
      return;
    }
    Thread thread = new Thread(this::runLoop, "orci-ai-event-consumer");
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
    try {
      while (running.get() && !Thread.currentThread().isInterrupted()) {
        try {
          consumer.pollOnce();
        } catch (RuntimeException exception) {
          if (!running.get() || Thread.currentThread().isInterrupted()) {
            break;
          }
          LOG.warn("Event consumer poll failed; retrying after backoff", exception);
          sleepBackoff();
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

  private void sleepBackoff() {
    try {
      Thread.sleep(ERROR_BACKOFF_MILLIS);
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
    }
  }
}
