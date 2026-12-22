package com.thewings.orchi.practice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.thewings.orchi.common.error.ApiErrorCode;
import com.thewings.orchi.common.error.DomainException;
import com.thewings.orchi.common.id.Ids;
import java.math.BigInteger;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class PracticeClockPolicyTest {

  private static final Instant CLOCK_NOW = Instant.parse("2026-12-14T10:30:00Z");

  private final PracticeProperties properties =
      new PracticeProperties(Duration.ofMinutes(5), Duration.ofHours(12));
  private final PracticeClockPolicy policy =
      new PracticeClockPolicy(Clock.fixed(CLOCK_NOW, ZoneOffset.UTC), properties);

  @Test
  void acceptsTimestampsUpToFutureToleranceAndRejectsBeyond() {
    assertThatCode(() -> policy.validateSessionStart(CLOCK_NOW.plus(Duration.ofMinutes(5))))
        .doesNotThrowAnyException();
    assertThatCode(
            () -> policy.validateSessionStart(CLOCK_NOW.plus(Duration.ofMinutes(5)).plusNanos(999)))
        .doesNotThrowAnyException();

    assertThatThrownBy(
            () ->
                policy.validateSessionStart(
                    CLOCK_NOW.plus(Duration.ofMinutes(5)).plus(1, ChronoUnit.MICROS)))
        .isInstanceOf(DomainException.class)
        .extracting(ex -> ((DomainException) ex).problem())
        .isEqualTo(ApiErrorCode.TIMESTAMP_IN_FUTURE);
  }

  @Test
  void enforcesRunOrderAndFutureBounds() {
    Instant sessionStart = Instant.parse("2026-12-14T10:00:00Z");

    assertThatCode(
            () ->
                policy.validateRun(
                    sessionStart,
                    Instant.parse("2026-12-14T10:00:00Z"),
                    Instant.parse("2026-12-14T10:05:00Z")))
        .doesNotThrowAnyException();

    assertThatThrownBy(
            () ->
                policy.validateRun(
                    sessionStart,
                    Instant.parse("2026-12-14T09:59:59Z"),
                    Instant.parse("2026-12-14T10:05:00Z")))
        .isInstanceOf(DomainException.class)
        .extracting(ex -> ((DomainException) ex).problem())
        .isEqualTo(ApiErrorCode.TIMESTAMP_ORDER);

    assertThatThrownBy(
            () ->
                policy.validateRun(
                    sessionStart,
                    Instant.parse("2026-12-14T10:05:00Z"),
                    Instant.parse("2026-12-14T10:05:00Z")))
        .isInstanceOf(DomainException.class)
        .extracting(ex -> ((DomainException) ex).problem())
        .isEqualTo(ApiErrorCode.TIMESTAMP_ORDER);

    assertThatThrownBy(
            () ->
                policy.validateRun(
                    sessionStart,
                    Instant.parse("2026-12-14T10:01:00Z"),
                    Instant.parse("2026-12-14T10:40:00Z")))
        .isInstanceOf(DomainException.class)
        .extracting(ex -> ((DomainException) ex).problem())
        .isEqualTo(ApiErrorCode.TIMESTAMP_IN_FUTURE);
  }

  @Test
  void enforcesSessionEndAgainstStartLatestRunAndFutureBound() {
    Instant sessionStart = Instant.parse("2026-12-14T10:00:00Z");
    Instant latestRunEnd = Instant.parse("2026-12-14T10:12:00Z");

    assertThatCode(() -> policy.validateSessionEnd(sessionStart, null, sessionStart))
        .doesNotThrowAnyException();
    assertThatCode(() -> policy.validateSessionEnd(sessionStart, latestRunEnd, latestRunEnd))
        .doesNotThrowAnyException();

    assertThatThrownBy(
            () ->
                policy.validateSessionEnd(
                    sessionStart, null, Instant.parse("2026-12-14T09:59:59Z")))
        .isInstanceOf(DomainException.class)
        .extracting(ex -> ((DomainException) ex).problem())
        .isEqualTo(ApiErrorCode.TIMESTAMP_ORDER);

    assertThatThrownBy(
            () ->
                policy.validateSessionEnd(
                    sessionStart, latestRunEnd, Instant.parse("2026-12-14T10:11:59Z")))
        .isInstanceOf(DomainException.class)
        .extracting(ex -> ((DomainException) ex).problem())
        .isEqualTo(ApiErrorCode.TIMESTAMP_ORDER);

    assertThatThrownBy(
            () ->
                policy.validateSessionEnd(
                    sessionStart, latestRunEnd, Instant.parse("2026-12-14T10:36:00Z")))
        .isInstanceOf(DomainException.class)
        .extracting(ex -> ((DomainException) ex).problem())
        .isEqualTo(ApiErrorCode.TIMESTAMP_IN_FUTURE);
  }

  @Test
  void requestFingerprintsIgnoreKeyOrderAndEquivalentNumericForms() {
    Map<String, Object> range1 = new LinkedHashMap<>();
    range1.put("fromMeasure", 1);
    range1.put("toMeasure", 8);
    Map<String, Object> range2 = new LinkedHashMap<>();
    range2.put("toMeasure", 8.0);
    range2.put("fromMeasure", 1);

    UUID userId = Ids.next();
    UUID sessionId = Ids.next();
    UUID versionId = Ids.next();
    UUID scorePartId = Ids.next();

    PracticeSessionCreateRequest first =
        new PracticeSessionCreateRequest(
            sessionId,
            versionId,
            scorePartId,
            range1,
            96.0,
            Map.of("a", 1, "b", Map.of("x", 2, "y", 3)),
            Map.of("muted", List.of()),
            OffsetDateTime.parse("2026-12-14T19:00:00+09:00"));
    PracticeSessionCreateRequest reordered =
        new PracticeSessionCreateRequest(
            sessionId,
            versionId,
            scorePartId,
            range2,
            96.0,
            Map.of("b", Map.of("y", 3, "x", 2), "a", 1),
            Map.of("muted", List.of()),
            OffsetDateTime.parse("2026-12-14T10:00:00Z"));
    PracticeSessionCreateRequest differentBpm =
        new PracticeSessionCreateRequest(
            sessionId,
            versionId,
            scorePartId,
            range1,
            100.0,
            Map.of("a", 1, "b", Map.of("x", 2, "y", 3)),
            Map.of("muted", List.of()),
            OffsetDateTime.parse("2026-12-14T10:00:00Z"));

    RequestFingerprints fingerprints = new RequestFingerprints(new ObjectMapper());
    assertThat(fingerprints.forSession(userId, first))
        .isEqualTo(fingerprints.forSession(userId, reordered));
    assertThat(fingerprints.forSession(userId, first))
        .isNotEqualTo(fingerprints.forSession(userId, differentBpm));
  }

  @Test
  void requestFingerprintsDistinguishLargeBigIntegersBeyondDoublePrecision() {
    UUID userId = Ids.next();
    UUID sessionId = Ids.next();
    UUID versionId = Ids.next();
    UUID scorePartId = Ids.next();

    // Both exceed 2^53 (and Long.MAX_VALUE) where doubleValue() loses low-bit precision.
    BigInteger bigA = new BigInteger("9223372036854775808");
    BigInteger bigB = new BigInteger("9223372036854775809");
    assertThat(bigA.doubleValue()).isEqualTo(bigB.doubleValue());

    PracticeSessionCreateRequest reqA =
        new PracticeSessionCreateRequest(
            sessionId,
            versionId,
            scorePartId,
            Map.of("fromMeasure", 1, "toMeasure", 8),
            96.0,
            Map.of("largeToken", bigA),
            Map.of("muted", List.of()),
            OffsetDateTime.parse("2026-12-14T10:00:00Z"));
    PracticeSessionCreateRequest reqB =
        new PracticeSessionCreateRequest(
            sessionId,
            versionId,
            scorePartId,
            Map.of("fromMeasure", 1, "toMeasure", 8),
            96.0,
            Map.of("largeToken", bigB),
            Map.of("muted", List.of()),
            OffsetDateTime.parse("2026-12-14T10:00:00Z"));

    RequestFingerprints fingerprints = new RequestFingerprints(new ObjectMapper());
    assertThat(fingerprints.forSession(userId, reqA))
        .isNotEqualTo(fingerprints.forSession(userId, reqB));
  }

  @Test
  void truncatesSubMicrosecondTimestampsBeforeOrderValidation() {
    Instant sessionStart = Instant.parse("2026-12-14T10:00:00Z");
    assertThatThrownBy(
            () ->
                policy.validateRun(
                    sessionStart,
                    Instant.parse("2026-12-14T10:01:00.000000100Z"),
                    Instant.parse("2026-12-14T10:01:00.000000900Z")))
        .isInstanceOf(DomainException.class)
        .extracting(ex -> ((DomainException) ex).problem())
        .isEqualTo(ApiErrorCode.TIMESTAMP_ORDER);
  }

  @Test
  void requestFingerprintsDistinguishExplicitNullEntryFromOmittedKey() {
    UUID userId = Ids.next();
    UUID sessionId = Ids.next();
    UUID versionId = Ids.next();
    UUID scorePartId = Ids.next();

    Map<String, Object> withNull = new LinkedHashMap<>();
    withNull.put("a", null);
    Map<String, Object> empty = Map.of();

    PracticeSessionCreateRequest reqWithNull =
        new PracticeSessionCreateRequest(
            sessionId,
            versionId,
            scorePartId,
            withNull,
            96.0,
            Map.of("k", 1),
            Map.of(),
            OffsetDateTime.parse("2026-12-14T10:00:00Z"));
    PracticeSessionCreateRequest reqEmpty =
        new PracticeSessionCreateRequest(
            sessionId,
            versionId,
            scorePartId,
            empty,
            96.0,
            Map.of("k", 1),
            Map.of(),
            OffsetDateTime.parse("2026-12-14T10:00:00Z"));

    RequestFingerprints fingerprints = new RequestFingerprints(new ObjectMapper());
    assertThat(fingerprints.forSession(userId, reqWithNull))
        .isNotEqualTo(fingerprints.forSession(userId, reqEmpty));

    PracticeRunCreateRequest runWithNull =
        new PracticeRunCreateRequest(
            1,
            withNull,
            OffsetDateTime.parse("2026-12-14T10:01:00Z"),
            OffsetDateTime.parse("2026-12-14T10:05:00Z"),
            List.of());
    PracticeRunCreateRequest runEmpty =
        new PracticeRunCreateRequest(
            1,
            empty,
            OffsetDateTime.parse("2026-12-14T10:01:00Z"),
            OffsetDateTime.parse("2026-12-14T10:05:00Z"),
            List.of());
    assertThat(fingerprints.forRun(sessionId, runWithNull))
        .isNotEqualTo(fingerprints.forRun(sessionId, runEmpty));
  }

  @Test
  void jacksonParsesOverflowExponent1e400AsPositiveInfinity() {
    ObjectMapper mapper = new ObjectMapper();
    UUID sessionId = Ids.next();
    UUID versionId = Ids.next();
    UUID scorePartId = Ids.next();
    UUID measureId = Ids.next();

    String sessionJson =
        """
        {
          "sessionId": "%s",
          "versionId": "%s",
          "scorePartId": "%s",
          "rangeSnapshot": {"overflow": 1e400},
          "bpm": 1e400,
          "judgmentSnapshot": {},
          "accompanimentSnapshot": {},
          "startedAt": "2026-12-14T10:00:00Z"
        }
        """
            .formatted(sessionId, versionId, scorePartId);
    PracticeSessionCreateRequest parsedSession =
        mapper.readValue(sessionJson, PracticeSessionCreateRequest.class);
    assertThat(parsedSession.bpm()).isEqualTo(Double.POSITIVE_INFINITY);
    assertThat(parsedSession.rangeSnapshot().get("overflow")).isEqualTo(Double.POSITIVE_INFINITY);

    String feedbackJson =
        """
        {
          "measureId": "%s",
          "metricType": "PITCH",
          "basisSnapshot": {"nested": [1e400]},
          "observationPayload": {},
          "judgmentStatus": "WITHIN",
          "confidence": 1e400,
          "analyzerVersion": "v1"
        }
        """
            .formatted(measureId);
    ComprehensiveFeedbackCreateRequest parsedFeedback =
        mapper.readValue(feedbackJson, ComprehensiveFeedbackCreateRequest.class);
    assertThat(parsedFeedback.confidence()).isEqualTo(Double.POSITIVE_INFINITY);
    assertThat(((List<?>) parsedFeedback.basisSnapshot().get("nested")).get(0))
        .isEqualTo(Double.POSITIVE_INFINITY);
  }
}
