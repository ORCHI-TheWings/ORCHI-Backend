package com.thewings.orchi.infra.sqs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.thewings.orchi.common.id.Ids;
import com.thewings.orchi.jobs.JobEvent;
import com.thewings.orchi.jobs.JobEventType;
import com.thewings.orchi.jobs.JobType;
import com.thewings.orchi.jobs.transport.AiRoute;
import com.thewings.orchi.jobs.transport.JobEventCodec;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.validation.BindValidationException;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import tools.jackson.databind.ObjectMapper;

/** Unit tests for {@link JobEventCodec} and {@link AiProperties} binding and validation. */
class JobEventCodecAndAiPropertiesTest {

  private static final Instant NOW = Instant.parse("2026-11-05T09:00:00Z");

  private final JobEventCodec codec = new JobEventCodec(new ObjectMapper());

  private final ApplicationContextRunner propertiesRunner =
      new ApplicationContextRunner().withUserConfiguration(AiPropsConfig.class);

  @EnableConfigurationProperties(AiProperties.class)
  static class AiPropsConfig {}

  @Test
  void decodesValidEventsAndIgnoresUnknownFields() {
    UUID eventId = Ids.next();
    UUID jobId = Ids.next();
    UUID versionId = Ids.next();

    String json =
        """
        {
          "schemaVersion": 2,
          "eventId": "%s",
          "eventType": "FAILED",
          "jobId": "%s",
          "jobType": "RECOGNITION",
          "versionId": "%s",
          "attempt": 2,
          "workerVersion": "orchi-ai-worker/0.2.0 recognition/0.1.0",
          "startedAt": "2026-11-05T09:00:01Z",
          "occurredAt": "2026-11-05T09:00:05Z",
          "error": {
            "code": "pipeline_error",
            "retryable": true,
            "message": "transient error"
          },
          "futureExtraField": "ignored"
        }
        """
            .formatted(eventId, jobId, versionId);

    JobEvent event = codec.decode(json);
    assertThat(event.jobId()).isEqualTo(jobId);
    assertThat(event.jobType()).isEqualTo(JobType.RECOGNITION);
    assertThat(event.versionId()).isEqualTo(versionId);
    assertThat(event.attempt()).isEqualTo(2);
    assertThat(event.eventType()).isEqualTo(JobEventType.FAILED);
    assertThat(event.workerVersion()).isEqualTo("orchi-ai-worker/0.2.0 recognition/0.1.0");
    assertThat(event.startedAt()).isEqualTo(NOW.plusSeconds(1));
    assertThat(event.occurredAt()).isEqualTo(NOW.plusSeconds(5));
    assertThat(event.error().code()).isEqualTo("pipeline_error");
    assertThat(event.error().retryable()).isTrue();
  }

  @Test
  void rejectsMalformedOrInvalidEventsWithIllegalArgumentException() {
    assertThatThrownBy(() -> codec.decode("{broken")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> codec.decode("{\"x\":1}"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> codec.decode("[]")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                codec.decode(
                    """
                    {
                      "schemaVersion": 2,
                      "eventId": "%s",
                      "eventType": "FAILED",
                      "jobId": "%s",
                      "jobType": "RECOGNITION",
                      "versionId": "%s",
                      "attempt": 1,
                      "workerVersion": "w/1",
                      "startedAt": "2026-11-05T09:00:00Z",
                      "occurredAt": "2026-11-05T09:00:01Z"
                    }
                    """
                        .formatted(Ids.next(), Ids.next(), Ids.next())))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("error");
  }

  @Test
  void aiPropertiesUsesContractDefaultsAndValidatesBounds() {
    propertiesRunner.run(
        context -> {
          assertThat(context).hasNotFailed();
          AiProperties props = context.getBean(AiProperties.class);
          assertThat(props.enabled()).isFalse();
          assertThat(props.route()).isEqualTo(AiRoute.DIRECT);
          assertThat(props.sqs().endpoint()).isNull();
          assertThat(props.sqs().region()).isEqualTo("us-east-1");
          assertThat(props.sqs().accessKey()).isEqualTo("x");
          assertThat(props.sqs().secretKey()).isEqualTo("x");
          assertThat(props.sqs().apiCallTimeout()).isEqualTo(Duration.ofSeconds(30));
          assertThat(props.sqs().apiCallAttemptTimeout()).isEqualTo(Duration.ofSeconds(25));
          assertThat(props.queues().restoration()).isEqualTo("orchi-restoration-requests");
          assertThat(props.queues().recognition()).isEqualTo("orchi-recognition-requests");
          assertThat(props.queues().events()).isEqualTo("orchi-job-events");
          assertThat(props.relayInterval()).isEqualTo(Duration.ofSeconds(1));
          assertThat(props.relayBackoffInitial()).isEqualTo(Duration.ofSeconds(2));
          assertThat(props.relayBackoffMax()).isEqualTo(Duration.ofMinutes(1));
          assertThat(props.watchdogInterval()).isEqualTo(Duration.ofMinutes(1));
          assertThat(props.eventWait()).isEqualTo(Duration.ofSeconds(20));
        });

    propertiesRunner
        .withPropertyValues("orchi.ai.relay-interval=0s")
        .run(
            context -> {
              assertThat(context).hasFailed();
              assertThat(context.getStartupFailure())
                  .rootCause()
                  .isInstanceOf(BindValidationException.class);
            });

    propertiesRunner
        .withPropertyValues("orchi.ai.watchdog-interval=-1s")
        .run(
            context -> {
              assertThat(context).hasFailed();
              assertThat(context.getStartupFailure())
                  .rootCause()
                  .isInstanceOf(BindValidationException.class);
            });

    propertiesRunner
        .withPropertyValues("orchi.ai.event-wait=21s")
        .run(
            context -> {
              assertThat(context).hasFailed();
              assertThat(context.getStartupFailure())
                  .rootCause()
                  .isInstanceOf(BindValidationException.class);
            });

    propertiesRunner
        .withPropertyValues("orchi.ai.sqs.api-call-timeout=0s")
        .run(
            context -> {
              assertThat(context).hasFailed();
              assertThat(context.getStartupFailure())
                  .rootCause()
                  .isInstanceOf(BindValidationException.class);
            });

    propertiesRunner
        .withPropertyValues(
            "orchi.ai.sqs.api-call-timeout=10s", "orchi.ai.sqs.api-call-attempt-timeout=25s")
        .run(
            context -> {
              assertThat(context).hasFailed();
              assertThat(context.getStartupFailure())
                  .rootCause()
                  .isInstanceOf(BindValidationException.class);
            });

    propertiesRunner
        .withPropertyValues("orchi.ai.event-wait=20s", "orchi.ai.sqs.api-call-attempt-timeout=20s")
        .run(
            context -> {
              assertThat(context).hasFailed();
              assertThat(context.getStartupFailure())
                  .rootCause()
                  .isInstanceOf(BindValidationException.class);
            });

    // Empty SQS endpoint is allowed when disabled (compose.yaml default), rejected when enabled.
    propertiesRunner
        .withPropertyValues("orchi.ai.enabled=false", "orchi.ai.sqs.endpoint=")
        .run(
            context -> {
              assertThat(context).hasNotFailed();
              assertThat(context.getBean(AiProperties.class).sqs().endpoint()).isNull();
            });

    propertiesRunner
        .withPropertyValues("orchi.ai.enabled=true", "orchi.ai.sqs.endpoint=")
        .run(
            context -> {
              assertThat(context).hasFailed();
              assertThat(context.getStartupFailure())
                  .rootCause()
                  .isInstanceOf(BindValidationException.class);
            });

    propertiesRunner
        .withPropertyValues("orchi.ai.enabled=true", "orchi.ai.sqs.endpoint=http://elasticmq:9324")
        .run(
            context -> {
              assertThat(context).hasNotFailed();
              assertThat(context.getBean(AiProperties.class).sqs().endpoint())
                  .isEqualTo(URI.create("http://elasticmq:9324"));
            });

    propertiesRunner
        .withPropertyValues("orchi.ai.relay-backoff-initial=0s")
        .run(
            context -> {
              assertThat(context).hasFailed();
              assertThat(context.getStartupFailure())
                  .rootCause()
                  .isInstanceOf(BindValidationException.class);
            });

    propertiesRunner
        .withPropertyValues("orchi.ai.relay-backoff-initial=10s", "orchi.ai.relay-backoff-max=5s")
        .run(
            context -> {
              assertThat(context).hasFailed();
              assertThat(context.getStartupFailure())
                  .rootCause()
                  .isInstanceOf(BindValidationException.class);
            });
  }
}
