package com.thewings.orchi.infra.sqs;

import com.thewings.orchi.jobs.transport.AiRoute;
import com.thewings.orchi.jobs.transport.QueueRole;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.net.URI;
import java.time.Duration;
import java.util.EnumMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * AI queue transport and scheduling settings under {@code orchi.ai.*} (Contracts C10).
 *
 * @param enabled whether SQS relay, event consumer and watchdog runners are active (default {@code
 *     false})
 * @param route recognition route controlling {@code payload.mode} and request queue (default {@code
 *     DIRECT})
 * @param sqs SQS broker connection and client timeout settings
 * @param queues queue names for restoration, recognition and events
 * @param relayInterval delay between outbox relay cycles (default {@code 1s})
 * @param relayBackoffInitial initial per-row backoff after a transient preparation failure (default
 *     {@code 2s})
 * @param relayBackoffMax maximum capped per-row preparation backoff (default {@code 1m})
 * @param watchdogInterval delay between watchdog {@code sweep} cycles (default {@code 1m})
 * @param eventWait SQS long-poll wait duration for the events queue (default {@code 20s}, max
 *     {@code 20s})
 */
@Validated
@ConfigurationProperties("orchi.ai")
public record AiProperties(
    @DefaultValue("false") boolean enabled,
    @DefaultValue("DIRECT") @NotNull AiRoute route,
    @DefaultValue @Valid @NotNull Sqs sqs,
    @DefaultValue @Valid @NotNull Queues queues,
    @DefaultValue("1s") @NotNull Duration relayInterval,
    @DefaultValue("2s") @NotNull Duration relayBackoffInitial,
    @DefaultValue("1m") @NotNull Duration relayBackoffMax,
    @DefaultValue("1m") @NotNull Duration watchdogInterval,
    @DefaultValue("20s") @NotNull Duration eventWait) {

  /** Maximum SQS {@code WaitTimeSeconds} allowed by the SQS API. */
  public static final Duration MAX_EVENT_WAIT = Duration.ofSeconds(20);

  /** Validates that {@code relayInterval} is strictly positive. */
  @AssertTrue(message = "relayInterval must be positive")
  public boolean isRelayIntervalPositive() {
    return relayInterval == null || (!relayInterval.isZero() && !relayInterval.isNegative());
  }

  /** Validates that {@code relayBackoffInitial} is strictly positive. */
  @AssertTrue(message = "relayBackoffInitial must be positive")
  public boolean isRelayBackoffInitialPositive() {
    return relayBackoffInitial == null
        || (!relayBackoffInitial.isZero() && !relayBackoffInitial.isNegative());
  }

  /**
   * Validates that {@code relayBackoffMax} is positive and at least {@code relayBackoffInitial}.
   */
  @AssertTrue(message = "relayBackoffMax must be >= relayBackoffInitial")
  public boolean isRelayBackoffMaxValid() {
    if (relayBackoffMax == null) {
      return true;
    }
    if (relayBackoffMax.isZero() || relayBackoffMax.isNegative()) {
      return false;
    }
    return relayBackoffInitial == null || relayBackoffMax.compareTo(relayBackoffInitial) >= 0;
  }

  /** Validates that {@code watchdogInterval} is strictly positive. */
  @AssertTrue(message = "watchdogInterval must be positive")
  public boolean isWatchdogIntervalPositive() {
    return watchdogInterval == null
        || (!watchdogInterval.isZero() && !watchdogInterval.isNegative());
  }

  /** Validates that {@code eventWait} is within the SQS {@code 0s..20s} long-polling range. */
  @AssertTrue(message = "eventWait must be between 0s and 20s")
  public boolean isEventWaitWithinSqsLimit() {
    return eventWait == null
        || (!eventWait.isNegative() && eventWait.compareTo(MAX_EVENT_WAIT) <= 0);
  }

  /**
   * Validates that {@code sqs.endpoint} is an absolute URI with a host whenever {@code
   * orchi.ai.enabled=true}; when disabled, an unset or empty endpoint (such as in {@code
   * compose.yaml}) is allowed.
   */
  @AssertTrue(message = "sqs.endpoint must be configured as an absolute URI when enabled")
  public boolean isEndpointConfiguredWhenEnabled() {
    if (!enabled) {
      return true;
    }
    return sqs != null
        && sqs.endpoint() != null
        && sqs.endpoint().isAbsolute()
        && sqs.endpoint().getHost() != null
        && !sqs.endpoint().getHost().isBlank();
  }

  /**
   * Validates that {@code sqs.apiCallAttemptTimeout} exceeds {@code eventWait} so SQS long polling
   * does not time out while waiting for events.
   */
  @AssertTrue(message = "sqs.apiCallAttemptTimeout must be greater than eventWait")
  public boolean isAttemptTimeoutGreaterThanEventWait() {
    if (sqs == null || sqs.apiCallAttemptTimeout() == null || eventWait == null) {
      return true;
    }
    return sqs.apiCallAttemptTimeout().compareTo(eventWait) > 0;
  }

  /**
   * SQS client connection and timeout settings, {@code orchi.ai.sqs.*}.
   *
   * @param endpoint SQS endpoint URL (local ElasticMQ or deployment {@code https://queue.<domain>};
   *     may be empty/unset while {@code orchi.ai.enabled=false})
   * @param region signing region
   * @param accessKey SQS access key (ElasticMQ ignores credentials; default {@code x})
   * @param secretKey SQS secret key (ElasticMQ ignores credentials; default {@code x})
   * @param apiCallTimeout total AWS SDK v2 API call timeout including retries (default {@code 30s})
   * @param apiCallAttemptTimeout per-attempt AWS SDK v2 HTTP call timeout (default {@code 25s},
   *     must exceed {@code orchi.ai.event-wait})
   */
  public record Sqs(
      URI endpoint,
      @DefaultValue("us-east-1") @NotBlank String region,
      @DefaultValue("x") @NotBlank String accessKey,
      @DefaultValue("x") @NotBlank String secretKey,
      @DefaultValue("30s") @NotNull Duration apiCallTimeout,
      @DefaultValue("25s") @NotNull Duration apiCallAttemptTimeout) {

    /** Validates that {@code apiCallTimeout} is strictly positive. */
    @AssertTrue(message = "apiCallTimeout must be positive")
    public boolean isApiCallTimeoutPositive() {
      return apiCallTimeout == null || (!apiCallTimeout.isZero() && !apiCallTimeout.isNegative());
    }

    /** Validates that {@code apiCallAttemptTimeout} is strictly positive. */
    @AssertTrue(message = "apiCallAttemptTimeout must be positive")
    public boolean isApiCallAttemptTimeoutPositive() {
      return apiCallAttemptTimeout == null
          || (!apiCallAttemptTimeout.isZero() && !apiCallAttemptTimeout.isNegative());
    }

    /** Validates that {@code apiCallTimeout} is not shorter than {@code apiCallAttemptTimeout}. */
    @AssertTrue(message = "apiCallTimeout must be >= apiCallAttemptTimeout")
    public boolean isApiCallTimeoutAtLeastAttemptTimeout() {
      if (apiCallTimeout == null || apiCallAttemptTimeout == null) {
        return true;
      }
      return apiCallTimeout.compareTo(apiCallAttemptTimeout) >= 0;
    }
  }

  /**
   * Logical queue names, {@code orchi.ai.queues.*}.
   *
   * @param restoration restoration request queue name
   * @param recognition recognition request queue name
   * @param events worker lifecycle events queue name
   */
  public record Queues(
      @DefaultValue("orchi-restoration-requests") @NotBlank String restoration,
      @DefaultValue("orchi-recognition-requests") @NotBlank String recognition,
      @DefaultValue("orchi-job-events") @NotBlank String events) {

    /** Returns an immutable map from {@link QueueRole} to configured queue name. */
    public Map<QueueRole, String> asRoleMap() {
      Map<QueueRole, String> map = new EnumMap<>(QueueRole.class);
      map.put(QueueRole.RESTORATION, restoration);
      map.put(QueueRole.RECOGNITION, recognition);
      map.put(QueueRole.EVENTS, events);
      return Map.copyOf(map);
    }
  }
}
