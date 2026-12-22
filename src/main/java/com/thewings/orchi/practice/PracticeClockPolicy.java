package com.thewings.orchi.practice;

import com.thewings.orchi.common.error.ApiErrorCode;
import com.thewings.orchi.common.error.DomainException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import org.springframework.stereotype.Component;

/**
 * Enforces the practice timestamp ordering, truncation and future-skew rules (specification §1.5,
 * E-11).
 *
 * <ul>
 *   <li>Precision: incoming client timestamps are truncated to microseconds ({@link
 *       ChronoUnit#MICROS}) before validation, fingerprinting and storage so PostgreSQL {@code
 *       timestamptz} rounding cannot alter stored values or break ordering constraints.
 *   <li>Ordering: {@code session.startedAt <= run.startedAt < run.endedAt <= session.endedAt} and
 *       {@code session.startedAt <= session.endedAt}; violations throw {@link
 *       ApiErrorCode#TIMESTAMP_ORDER}.
 *   <li>Future bound: no client-supplied timestamp may be strictly after {@code now +
 *       orchi.practice.future-tolerance}; violations throw {@link
 *       ApiErrorCode#TIMESTAMP_IN_FUTURE}.
 * </ul>
 */
@Component
public class PracticeClockPolicy {

  private final Clock clock;
  private final PracticeProperties properties;

  /** Creates the policy on the application clock and practice properties. */
  public PracticeClockPolicy(Clock clock, PracticeProperties properties) {
    this.clock = Objects.requireNonNull(clock, "clock");
    this.properties = Objects.requireNonNull(properties, "properties");
  }

  /**
   * Truncates {@code timestamp} to microsecond precision matching PostgreSQL {@code timestamptz}.
   */
  public static Instant truncateToMicros(Instant timestamp) {
    return Objects.requireNonNull(timestamp, "timestamp").truncatedTo(ChronoUnit.MICROS);
  }

  /** Converts {@code timestamp} to UTC and truncates it to microsecond precision. */
  public static Instant truncateToMicros(OffsetDateTime timestamp) {
    return truncateToMicros(Objects.requireNonNull(timestamp, "timestamp").toInstant());
  }

  /** Returns today's calendar date in {@code zone} according to the application clock. */
  public LocalDate todayIn(ZoneId zone) {
    return clock.instant().atZone(Objects.requireNonNull(zone, "zone")).toLocalDate();
  }

  /**
   * Validates the start time of a new practice session.
   *
   * @throws DomainException {@code 400 TIMESTAMP_IN_FUTURE} when {@code startedAt} exceeds the
   *     configured future tolerance
   */
  public void validateSessionStart(Instant startedAt) {
    requireNotInFuture(truncateToMicros(startedAt));
  }

  /**
   * Validates the start and end times of a practice run against its parent session.
   *
   * @throws DomainException {@code 400 TIMESTAMP_ORDER} when {@code sessionStartedAt <=
   *     runStartedAt < runEndedAt} does not hold; {@code 400 TIMESTAMP_IN_FUTURE} when either
   *     timestamp exceeds the configured future tolerance
   */
  public void validateRun(Instant sessionStartedAt, Instant runStartedAt, Instant runEndedAt) {
    Instant sessionStart = truncateToMicros(sessionStartedAt);
    Instant runStart = truncateToMicros(runStartedAt);
    Instant runEnd = truncateToMicros(runEndedAt);
    if (runStart.isBefore(sessionStart) || !runEnd.isAfter(runStart)) {
      throw new DomainException(ApiErrorCode.TIMESTAMP_ORDER);
    }
    requireNotInFuture(runStart);
    requireNotInFuture(runEnd);
  }

  /**
   * Validates the end time of an {@code ENDED} practice session against its start time and latest
   * recorded run (if any).
   *
   * @param sessionStartedAt start time of the session
   * @param latestRunEndedAt latest {@code endedAt} among recorded runs, or {@code null} when the
   *     session has no runs
   * @param sessionEndedAt end time supplied by the client
   * @throws DomainException {@code 400 TIMESTAMP_ORDER} when {@code sessionEndedAt} precedes {@code
   *     sessionStartedAt} or {@code latestRunEndedAt}; {@code 400 TIMESTAMP_IN_FUTURE} when {@code
   *     sessionEndedAt} exceeds the configured future tolerance
   */
  public void validateSessionEnd(
      Instant sessionStartedAt, Instant latestRunEndedAt, Instant sessionEndedAt) {
    Instant sessionStart = truncateToMicros(sessionStartedAt);
    Instant latestRunEnd = latestRunEndedAt == null ? null : truncateToMicros(latestRunEndedAt);
    Instant sessionEnd = truncateToMicros(sessionEndedAt);
    if (sessionEnd.isBefore(sessionStart)
        || (latestRunEnd != null && sessionEnd.isBefore(latestRunEnd))) {
      throw new DomainException(ApiErrorCode.TIMESTAMP_ORDER);
    }
    requireNotInFuture(sessionEnd);
  }

  /** Returns the latest client timestamp currently accepted under the configured tolerance. */
  public Instant futureLimit() {
    return clock.instant().plus(properties.futureTolerance());
  }

  private void requireNotInFuture(Instant timestamp) {
    if (timestamp.isAfter(futureLimit())) {
      throw new DomainException(ApiErrorCode.TIMESTAMP_IN_FUTURE);
    }
  }
}
