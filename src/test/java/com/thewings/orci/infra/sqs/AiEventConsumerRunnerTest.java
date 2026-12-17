package com.thewings.orci.infra.sqs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.thewings.orci.jobs.transport.JobEventConsumer;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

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

  private static void awaitNotRunning(AiEventConsumerRunner runner, Duration timeout)
      throws InterruptedException {
    Instant deadline = Instant.now().plus(timeout);
    while (runner.isRunning() && Instant.now().isBefore(deadline)) {
      Thread.sleep(20L);
    }
  }
}
