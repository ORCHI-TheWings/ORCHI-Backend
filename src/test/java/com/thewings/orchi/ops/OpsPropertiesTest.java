package com.thewings.orchi.ops;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/**
 * Unit tests for {@link RetentionProperties}, {@link OpsProperties} binding/validation, and {@link
 * OpsScheduler} initial-delay wiring.
 */
class OpsPropertiesTest {

  private final ApplicationContextRunner contextRunner =
      new ApplicationContextRunner().withUserConfiguration(PropsConfig.class);

  @Test
  void defaultsMatchSpecification() {
    contextRunner.run(
        context -> {
          assertThat(context).hasNotFailed();
          RetentionProperties retention = context.getBean(RetentionProperties.class);
          OpsProperties ops = context.getBean(OpsProperties.class);
          assertThat(retention.period()).isEqualTo(Duration.ofDays(14));
          assertThat(ops.schedulingEnabled()).isTrue();
          assertThat(ops.staleSessionInitialDelay()).isEqualTo(Duration.ofMinutes(1));
          assertThat(ops.staleSessionInterval()).isEqualTo(Duration.ofMinutes(10));
          assertThat(ops.retentionInitialDelay()).isEqualTo(Duration.ofMinutes(5));
          assertThat(ops.retentionInterval()).isEqualTo(Duration.ofHours(24));
        });
  }

  @Test
  void allowsZeroInitialDelaysAndRejectsNegativeInitialDelays() {
    contextRunner
        .withPropertyValues(
            "orchi.ops.stale-session-initial-delay=0s", "orchi.ops.retention-initial-delay=0s")
        .run(
            context -> {
              assertThat(context).hasNotFailed();
              OpsProperties ops = context.getBean(OpsProperties.class);
              assertThat(ops.staleSessionInitialDelay()).isEqualTo(Duration.ZERO);
              assertThat(ops.retentionInitialDelay()).isEqualTo(Duration.ZERO);
            });
    contextRunner
        .withPropertyValues("orchi.ops.stale-session-initial-delay=-1s")
        .run(context -> assertThat(context).hasFailed());
    contextRunner
        .withPropertyValues("orchi.ops.retention-initial-delay=-1m")
        .run(context -> assertThat(context).hasFailed());
  }

  @Test
  void rejectsNonPositiveRetentionPeriod() {
    contextRunner
        .withPropertyValues("orchi.retention.period=0s")
        .run(context -> assertThat(context).hasFailed());
  }

  @Test
  void rejectsNonPositiveSchedulerIntervals() {
    contextRunner
        .withPropertyValues("orchi.ops.stale-session-interval=0s")
        .run(context -> assertThat(context).hasFailed());
    contextRunner
        .withPropertyValues("orchi.ops.retention-interval=-1m")
        .run(context -> assertThat(context).hasFailed());
  }

  @Test
  void schedulerUsesInitialDelaysSeparatelyFromIntervals() {
    StaleSessionCleanupJob staleJob = mock(StaleSessionCleanupJob.class);
    RetentionCleanupJob retentionJob = mock(RetentionCleanupJob.class);
    Map<String, ScheduledExecutorService> executors = new LinkedHashMap<>();

    OpsScheduler scheduler =
        new OpsScheduler(
            staleJob,
            retentionJob,
            Duration.ofMinutes(1),
            Duration.ofMinutes(10),
            Duration.ofMinutes(5),
            Duration.ofHours(24),
            name -> {
              ScheduledExecutorService exec = mock(ScheduledExecutorService.class);
              executors.put(name, exec);
              return exec;
            });

    scheduler.start();
    assertThat(scheduler.isRunning()).isTrue();
    assertThat(executors)
        .containsOnlyKeys("orchi-stale-session-cleanup", "orchi-retention-cleanup");

    verify(executors.get("orchi-stale-session-cleanup"))
        .scheduleWithFixedDelay(
            any(Runnable.class),
            eq(Duration.ofMinutes(1).toMillis()),
            eq(Duration.ofMinutes(10).toMillis()),
            eq(TimeUnit.MILLISECONDS));
    verify(executors.get("orchi-retention-cleanup"))
        .scheduleWithFixedDelay(
            any(Runnable.class),
            eq(Duration.ofMinutes(5).toMillis()),
            eq(Duration.ofHours(24).toMillis()),
            eq(TimeUnit.MILLISECONDS));

    scheduler.stop();
    assertThat(scheduler.isRunning()).isFalse();
    verify(executors.get("orchi-stale-session-cleanup")).shutdownNow();
    verify(executors.get("orchi-retention-cleanup")).shutdownNow();
  }

  @Configuration(proxyBeanMethods = false)
  @EnableConfigurationProperties({RetentionProperties.class, OpsProperties.class})
  static class PropsConfig {}
}
