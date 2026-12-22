package com.thewings.orchi.infra.sqs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.thewings.orchi.jobs.transport.JobEventConsumer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.IntPredicate;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/** Unit tests for {@link AiEventConsumerRunner} lifecycle and error handling. */
class AiEventConsumerRunnerTest {

  @Test
  void errorInConsumerStopsRunnerAndMarksNotRunning() throws Exception {
    CountDownLatch invoked = new CountDownLatch(1);
    JobEventConsumer stubConsumer = mock(JobEventConsumer.class);
    when(stubConsumer.pollOnce())
        .thenAnswer(
            invocation -> {
              invoked.countDown();
              throw new AssertionError("fatal test error");
            });

    AiEventConsumerRunner runner = new AiEventConsumerRunner(stubConsumer);
    runner.start();

    assertThat(invoked.await(5, TimeUnit.SECONDS)).isTrue();
    awaitNotRunning(runner, Duration.ofSeconds(5));
    assertThat(runner.isRunning()).isFalse();

    // Subsequent stop is a safe no-op.
    runner.stop();
    assertThat(runner.isRunning()).isFalse();
  }

  @Test
  void runtimeExceptionDoesNotStopRunner() throws Exception {
    AtomicInteger calls = new AtomicInteger();
    CountDownLatch secondCall = new CountDownLatch(2);
    JobEventConsumer stubConsumer = mock(JobEventConsumer.class);
    when(stubConsumer.pollOnce())
        .thenAnswer(
            invocation -> {
              int n = calls.incrementAndGet();
              secondCall.countDown();
              if (n == 1) {
                throw new RuntimeException("transient failure");
              }
              return 0;
            });

    AiEventConsumerRunner runner = new AiEventConsumerRunner(stubConsumer);
    try {
      runner.start();
      assertThat(secondCall.await(5, TimeUnit.SECONDS)).isTrue();
      assertThat(runner.isRunning()).isTrue();
    } finally {
      runner.stop();
    }
    assertThat(runner.isRunning()).isFalse();
  }

  @Test
  void backsOffExponentiallyAndResetsOnSuccess() throws Exception {
    // 6 failures, 1 success, 1 failure -> 7 recorded sleeps resetting to 500ms after success.
    List<Long> resetSleeps = runBackoffScenario(8, call -> call != 7, 7);
    assertThat(resetSleeps).containsExactly(500L, 1_000L, 2_000L, 4_000L, 8_000L, 16_000L, 500L);

    // 8 consecutive failures -> capped at 30_000ms for the last two backoffs.
    List<Long> cappedSleeps = runBackoffScenario(8, call -> true, 8);
    assertThat(cappedSleeps)
        .containsExactly(500L, 1_000L, 2_000L, 4_000L, 8_000L, 16_000L, 30_000L, 30_000L);
  }

  @Test
  void logsStackTraceOnlyOnFirstConsecutiveFailure() throws Exception {
    // 1-second step per failure: 5 failures stay within the 60s summary window -> 0 summaries.
    List<ILoggingEvent> withinWindowEvents = runLogThrottleScenario(Duration.ofSeconds(1));
    List<ILoggingEvent> withinWindowWarnsWithStack =
        withinWindowEvents.stream()
            .filter(event -> event.getLevel() == Level.WARN && event.getThrowableProxy() != null)
            .toList();
    List<ILoggingEvent> withinWindowSummaryWarns =
        withinWindowEvents.stream()
            .filter(event -> event.getLevel() == Level.WARN && event.getThrowableProxy() == null)
            .toList();
    List<ILoggingEvent> withinWindowInfos =
        withinWindowEvents.stream().filter(event -> event.getLevel() == Level.INFO).toList();

    assertThat(withinWindowWarnsWithStack).hasSize(1);
    assertThat(withinWindowSummaryWarns).isEmpty();
    assertThat(withinWindowInfos)
        .hasSize(1)
        .extracting(ILoggingEvent::getFormattedMessage)
        .containsExactly("AI event consumer recovered after 5 failures");

    // 61-second step per failure: failures 2..5 each cross 60s -> 4 stackless summary WARNs.
    List<ILoggingEvent> spacedEvents = runLogThrottleScenario(Duration.ofSeconds(61));
    List<ILoggingEvent> spacedWarnsWithStack =
        spacedEvents.stream()
            .filter(event -> event.getLevel() == Level.WARN && event.getThrowableProxy() != null)
            .toList();
    List<ILoggingEvent> spacedSummaryWarns =
        spacedEvents.stream()
            .filter(event -> event.getLevel() == Level.WARN && event.getThrowableProxy() == null)
            .toList();
    List<ILoggingEvent> spacedInfos =
        spacedEvents.stream().filter(event -> event.getLevel() == Level.INFO).toList();

    assertThat(spacedWarnsWithStack).hasSize(1);
    assertThat(spacedSummaryWarns).hasSize(4);
    assertThat(spacedSummaryWarns)
        .extracting(ILoggingEvent::getFormattedMessage)
        .containsExactly(
            "AI event consumer poll still failing: 2 consecutive failures; last: boom-2",
            "AI event consumer poll still failing: 3 consecutive failures; last: boom-3",
            "AI event consumer poll still failing: 4 consecutive failures; last: boom-4",
            "AI event consumer poll still failing: 5 consecutive failures; last: boom-5");
    assertThat(spacedInfos)
        .hasSize(1)
        .extracting(ILoggingEvent::getFormattedMessage)
        .containsExactly("AI event consumer recovered after 5 failures");
  }

  private static List<Long> runBackoffScenario(
      int totalCalls, IntPredicate shouldFail, int expectedSleepCount) throws Exception {
    AtomicInteger calls = new AtomicInteger();
    List<Long> recordedSleeps = new CopyOnWriteArrayList<>();
    CountDownLatch sleepsRecorded = new CountDownLatch(expectedSleepCount);
    CountDownLatch blockUntilStopped = new CountDownLatch(1);

    JobEventConsumer stubConsumer = mock(JobEventConsumer.class);
    when(stubConsumer.pollOnce())
        .thenAnswer(
            invocation -> {
              int call = calls.incrementAndGet();
              if (call > totalCalls) {
                try {
                  blockUntilStopped.await();
                } catch (InterruptedException interrupted) {
                  Thread.currentThread().interrupt();
                }
                return 0;
              }
              if (shouldFail.test(call)) {
                throw new RuntimeException("poll failure " + call);
              }
              return 0;
            });

    AiEventConsumerRunner runner =
        new AiEventConsumerRunner(
            stubConsumer,
            millis -> {
              recordedSleeps.add(millis);
              sleepsRecorded.countDown();
            },
            Clock.fixed(Instant.parse("2026-11-05T09:00:00Z"), ZoneOffset.UTC));
    try {
      runner.start();
      assertThat(sleepsRecorded.await(5, TimeUnit.SECONDS)).isTrue();
    } finally {
      runner.stop();
    }
    assertThat(runner.isRunning()).isFalse();
    return recordedSleeps;
  }

  private static List<ILoggingEvent> runLogThrottleScenario(Duration stepPerFailure)
      throws Exception {
    Logger logger = (Logger) LoggerFactory.getLogger(AiEventConsumerRunner.class);
    ListAppender<ILoggingEvent> appender = new ListAppender<>();
    appender.start();
    logger.addAppender(appender);

    AdvancingClock clock = new AdvancingClock(Instant.parse("2026-11-05T09:00:00Z"));
    AtomicInteger calls = new AtomicInteger();
    CountDownLatch recoveryCompleted = new CountDownLatch(1);
    CountDownLatch blockUntilStopped = new CountDownLatch(1);

    JobEventConsumer stubConsumer = mock(JobEventConsumer.class);
    when(stubConsumer.pollOnce())
        .thenAnswer(
            invocation -> {
              int call = calls.incrementAndGet();
              if (call <= 5) {
                clock.advance(stepPerFailure);
                throw new RuntimeException("boom-" + call);
              }
              if (call == 6) {
                return 0;
              }
              // Call 7 only starts after call 6's recovery INFO log has been emitted.
              recoveryCompleted.countDown();
              try {
                blockUntilStopped.await();
              } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
              }
              return 0;
            });

    AiEventConsumerRunner runner = new AiEventConsumerRunner(stubConsumer, millis -> {}, clock);
    try {
      runner.start();
      assertThat(recoveryCompleted.await(5, TimeUnit.SECONDS)).isTrue();
    } finally {
      runner.stop();
      logger.detachAppender(appender);
      appender.stop();
    }
    return List.copyOf(appender.list);
  }

  private static final class AdvancingClock extends Clock {
    private final AtomicReference<Instant> current;
    private final ZoneId zone;

    private AdvancingClock(Instant initial) {
      this(initial, ZoneOffset.UTC);
    }

    private AdvancingClock(Instant initial, ZoneId zone) {
      this.current = new AtomicReference<>(initial);
      this.zone = zone;
    }

    private void advance(Duration delta) {
      current.updateAndGet(instant -> instant.plus(delta));
    }

    @Override
    public ZoneId getZone() {
      return zone;
    }

    @Override
    public Clock withZone(ZoneId targetZone) {
      return new AdvancingClock(current.get(), targetZone);
    }

    @Override
    public Instant instant() {
      return current.get();
    }
  }

  private static void awaitNotRunning(AiEventConsumerRunner runner, Duration timeout)
      throws InterruptedException {
    Instant deadline = Instant.now().plus(timeout);
    while (runner.isRunning() && Instant.now().isBefore(deadline)) {
      Thread.sleep(20L);
    }
  }
}
