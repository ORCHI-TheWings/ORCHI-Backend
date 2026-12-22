package com.thewings.orchi.jobs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.thewings.orchi.common.id.Ids;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.validation.BindValidationException;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** Unit tests for {@link JobEvent} boundary validation and {@link JobsProperties} constraints. */
class JobEventAndPropertiesTest {

  private static final Instant NOW = Instant.parse("2026-11-05T09:00:00Z");

  private final ApplicationContextRunner propertiesRunner =
      new ApplicationContextRunner()
          .withUserConfiguration(JobsPropsConfig.class)
          .withPropertyValues(
              "orchi.jobs.retry-delays=30s,120s",
              "orchi.jobs.recognition-timeout=10m",
              "orchi.jobs.dispatch-wait-limit=30m",
              "orchi.jobs.dispatch-types=RECOGNITION");

  @EnableConfigurationProperties(JobsProperties.class)
  static class JobsPropsConfig {}

  @Test
  void failedEventRequiresErrorAndForbidsResult() {
    UUID jobId = Ids.next();
    UUID versionId = Ids.next();

    assertThatThrownBy(
            () ->
                new JobEvent(
                    jobId,
                    JobType.RECOGNITION,
                    versionId,
                    1,
                    JobEventType.FAILED,
                    "worker/1.0",
                    NOW,
                    NOW,
                    null,
                    null))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("error");

    assertThatThrownBy(
            () ->
                new JobEvent(
                    jobId,
                    JobType.RECOGNITION,
                    versionId,
                    1,
                    JobEventType.FAILED,
                    "worker/1.0",
                    NOW,
                    NOW,
                    Map.of(),
                    new JobError("pipeline_error", true)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("result");
  }

  @Test
  void succeededEventRequiresResultAndForbidsError() {
    UUID jobId = Ids.next();
    UUID versionId = Ids.next();

    assertThatThrownBy(
            () ->
                new JobEvent(
                    jobId,
                    JobType.RECOGNITION,
                    versionId,
                    1,
                    JobEventType.SUCCEEDED,
                    "worker/1.0",
                    NOW,
                    NOW,
                    null,
                    null))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("result");

    assertThatThrownBy(
            () ->
                new JobEvent(
                    jobId,
                    JobType.RECOGNITION,
                    versionId,
                    1,
                    JobEventType.SUCCEEDED,
                    "worker/1.0",
                    NOW,
                    NOW,
                    Map.of(),
                    new JobError("pipeline_error", false)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("error");
  }

  @Test
  void startedEventRequiresWorkerVersionAndStartedAtAndForbidsResultOrError() {
    UUID jobId = Ids.next();
    UUID versionId = Ids.next();

    JobEvent valid =
        new JobEvent(
            jobId,
            JobType.RECOGNITION,
            versionId,
            1,
            JobEventType.STARTED,
            "worker/1.0",
            NOW,
            NOW,
            null,
            null);
    assertThat(valid.startedAt()).isEqualTo(NOW);
    assertThat(valid.workerVersion()).isEqualTo("worker/1.0");

    assertThatThrownBy(
            () ->
                new JobEvent(
                    jobId,
                    JobType.RECOGNITION,
                    versionId,
                    1,
                    JobEventType.STARTED,
                    null,
                    NOW,
                    NOW,
                    null,
                    null))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("workerVersion");

    assertThatThrownBy(
            () ->
                new JobEvent(
                    jobId,
                    JobType.RECOGNITION,
                    versionId,
                    1,
                    JobEventType.STARTED,
                    "   ",
                    NOW,
                    NOW,
                    null,
                    null))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("workerVersion");

    assertThatThrownBy(
            () ->
                new JobEvent(
                    jobId,
                    JobType.RECOGNITION,
                    versionId,
                    1,
                    JobEventType.STARTED,
                    "worker/1.0",
                    null,
                    NOW,
                    null,
                    null))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("startedAt");

    assertThatThrownBy(
            () ->
                new JobEvent(
                    jobId,
                    JobType.RECOGNITION,
                    versionId,
                    1,
                    JobEventType.STARTED,
                    "worker/1.0",
                    NOW,
                    NOW,
                    Map.of(),
                    null))
        .isInstanceOf(IllegalArgumentException.class);

    assertThatThrownBy(
            () ->
                new JobEvent(
                    jobId,
                    JobType.RECOGNITION,
                    versionId,
                    1,
                    JobEventType.STARTED,
                    "worker/1.0",
                    NOW,
                    NOW,
                    null,
                    new JobError("x", false)))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void commonEventAndErrorFieldsAreValidatedAtBoundary() {
    UUID jobId = Ids.next();
    UUID versionId = Ids.next();

    assertThatThrownBy(
            () ->
                new JobEvent(
                    null,
                    JobType.RECOGNITION,
                    versionId,
                    1,
                    JobEventType.STARTED,
                    "worker/1.0",
                    NOW,
                    NOW,
                    null,
                    null))
        .isInstanceOf(IllegalArgumentException.class);

    assertThatThrownBy(
            () ->
                new JobEvent(
                    jobId,
                    null,
                    versionId,
                    1,
                    JobEventType.STARTED,
                    "worker/1.0",
                    NOW,
                    NOW,
                    null,
                    null))
        .isInstanceOf(IllegalArgumentException.class);

    assertThatThrownBy(
            () ->
                new JobEvent(
                    jobId,
                    JobType.RECOGNITION,
                    null,
                    1,
                    JobEventType.STARTED,
                    "worker/1.0",
                    NOW,
                    NOW,
                    null,
                    null))
        .isInstanceOf(IllegalArgumentException.class);

    assertThatThrownBy(
            () ->
                new JobEvent(
                    jobId,
                    JobType.RECOGNITION,
                    versionId,
                    0,
                    JobEventType.STARTED,
                    "worker/1.0",
                    NOW,
                    NOW,
                    null,
                    null))
        .isInstanceOf(IllegalArgumentException.class);

    assertThatThrownBy(() -> new JobError(null, false))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new JobError("   ", true))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void jobsPropertiesBoundsMaxAttemptsBetweenOneAndThree() {
    propertiesRunner
        .withPropertyValues("orchi.jobs.max-attempts=0")
        .run(
            context -> {
              assertThat(context).hasFailed();
              assertThat(context.getStartupFailure())
                  .rootCause()
                  .isInstanceOf(BindValidationException.class);
            });

    propertiesRunner
        .withPropertyValues("orchi.jobs.max-attempts=4")
        .run(
            context -> {
              assertThat(context).hasFailed();
              assertThat(context.getStartupFailure())
                  .rootCause()
                  .isInstanceOf(BindValidationException.class);
            });

    propertiesRunner
        .withPropertyValues("orchi.jobs.max-attempts=3")
        .run(
            context -> {
              assertThat(context).hasNotFailed();
              assertThat(context.getBean(JobsProperties.class).maxAttempts()).isEqualTo(3);
            });
  }

  @Test
  void jobsPropertiesEnforcesSqsRetryDelayLimitAndDispatchWaitMargin() {
    // 1799s exceeds both SQS 900s limit and the 1m margin below 30m dispatchWaitLimit -> fails.
    propertiesRunner
        .withPropertyValues(
            "orchi.jobs.max-attempts=3",
            "orchi.jobs.retry-delays=30s,1799s",
            "orchi.jobs.dispatch-wait-limit=30m")
        .run(
            context -> {
              assertThat(context).hasFailed();
              assertThat(context.getStartupFailure())
                  .rootCause()
                  .isInstanceOf(BindValidationException.class);
            });

    // 901s exceeds SQS 900s DelaySeconds limit even with 30m dispatchWaitLimit -> fails.
    propertiesRunner
        .withPropertyValues(
            "orchi.jobs.max-attempts=3",
            "orchi.jobs.retry-delays=30s,901s",
            "orchi.jobs.dispatch-wait-limit=30m")
        .run(
            context -> {
              assertThat(context).hasFailed();
              assertThat(context.getStartupFailure())
                  .rootCause()
                  .isInstanceOf(BindValidationException.class)
                  .hasMessageContaining("900s");
            });

    // Negative retry delay -> fails.
    propertiesRunner
        .withPropertyValues(
            "orchi.jobs.max-attempts=3",
            "orchi.jobs.retry-delays=-1s",
            "orchi.jobs.dispatch-wait-limit=30m")
        .run(
            context -> {
              assertThat(context).hasFailed();
              assertThat(context.getStartupFailure())
                  .rootCause()
                  .isInstanceOf(BindValidationException.class)
                  .hasMessageContaining("900s");
            });

    // 241s is within 900s but less than 1m shorter than 5m (300s) dispatchWaitLimit -> fails.
    propertiesRunner
        .withPropertyValues(
            "orchi.jobs.max-attempts=3",
            "orchi.jobs.retry-delays=30s,241s",
            "orchi.jobs.dispatch-wait-limit=5m")
        .run(
            context -> {
              assertThat(context).hasFailed();
              assertThat(context.getStartupFailure())
                  .rootCause()
                  .isInstanceOf(BindValidationException.class)
                  .hasMessageContaining("dispatchWaitLimit");
            });

    // Valid: 900s with 30m dispatchWaitLimit and 240s with 5m dispatchWaitLimit.
    propertiesRunner
        .withPropertyValues(
            "orchi.jobs.max-attempts=3",
            "orchi.jobs.retry-delays=30s,900s",
            "orchi.jobs.dispatch-wait-limit=30m")
        .run(context -> assertThat(context).hasNotFailed());

    propertiesRunner
        .withPropertyValues(
            "orchi.jobs.max-attempts=3",
            "orchi.jobs.retry-delays=30s,240s",
            "orchi.jobs.dispatch-wait-limit=5m")
        .run(context -> assertThat(context).hasNotFailed());
  }

  @Test
  void jobsPropertiesDefaultsAndValidatesClockSkewTolerance() {
    propertiesRunner
        .withPropertyValues("orchi.jobs.max-attempts=3")
        .run(
            context -> {
              assertThat(context).hasNotFailed();
              assertThat(context.getBean(JobsProperties.class).clockSkewTolerance())
                  .isEqualTo(Duration.ofMinutes(5));
            });

    propertiesRunner
        .withPropertyValues("orchi.jobs.max-attempts=3", "orchi.jobs.clock-skew-tolerance=0s")
        .run(
            context -> {
              assertThat(context).hasFailed();
              assertThat(context.getStartupFailure())
                  .rootCause()
                  .isInstanceOf(BindValidationException.class)
                  .hasMessageContaining("clockSkewTolerance");
            });

    propertiesRunner
        .withPropertyValues("orchi.jobs.max-attempts=3", "orchi.jobs.clock-skew-tolerance=-1m")
        .run(
            context -> {
              assertThat(context).hasFailed();
              assertThat(context.getStartupFailure())
                  .rootCause()
                  .isInstanceOf(BindValidationException.class)
                  .hasMessageContaining("clockSkewTolerance");
            });

    propertiesRunner
        .withPropertyValues("orchi.jobs.max-attempts=3", "orchi.jobs.clock-skew-tolerance=2m")
        .run(
            context -> {
              assertThat(context).hasNotFailed();
              assertThat(context.getBean(JobsProperties.class).clockSkewTolerance())
                  .isEqualTo(Duration.ofMinutes(2));
            });
  }

  @Test
  void jobsPropertiesRequiresPositiveRecognitionTimeoutAndDispatchWaitLimit() {
    for (String invalid : new String[] {"0s", "-1m"}) {
      propertiesRunner
          .withPropertyValues(
              "orchi.jobs.max-attempts=3", "orchi.jobs.recognition-timeout=" + invalid)
          .run(
              context -> {
                assertThat(context).hasFailed();
                assertThat(context.getStartupFailure())
                    .rootCause()
                    .isInstanceOf(BindValidationException.class)
                    .hasMessageContaining("recognitionTimeout");
              });

      propertiesRunner
          .withPropertyValues(
              "orchi.jobs.max-attempts=3",
              "orchi.jobs.retry-delays=",
              "orchi.jobs.dispatch-wait-limit=" + invalid)
          .run(
              context -> {
                assertThat(context).hasFailed();
                assertThat(context.getStartupFailure())
                    .rootCause()
                    .isInstanceOf(BindValidationException.class)
                    .hasMessageContaining("dispatchWaitLimit");
              });
    }
  }
}
