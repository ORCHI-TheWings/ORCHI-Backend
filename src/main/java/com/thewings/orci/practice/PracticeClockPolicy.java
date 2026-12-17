package com.thewings.orci.practice;

import com.thewings.orci.common.error.ApiErrorCode;
import com.thewings.orci.common.error.DomainException;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import org.springframework.stereotype.Component;

/**
 * Enforces the practice timestamp ordering and future-skew rules (specification §1.5, E-11).
 *
 * <ul>
 *   <li>Ordering: {@code session.startedAt <= run.startedAt < run.endedAt <= session.endedAt} and
 *       {@code session.startedAt <= session.endedAt}; violations throw {@link
 *       ApiErrorCode#TIMESTAMP_ORDER}.
 *   <li>Future bound: no client-supplied timestamp may be strictly after {@code now +
 *       orci.practice.future-tolerance}; violations throw {@link ApiErrorCode#TIMESTAMP_IN_FUTURE}.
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
   * Validates the start time of a new practice session.
   *
   * @throws DomainException {@code 400 TIMESTAMP_IN_FUTURE} when {@code startedAt} exceeds the
   *     configured future tolerance
   */
  public void validateSessionStart(Instant startedAt) {
    Objects.requireNonNull(startedAt, "startedAt");
    requireNotInFuture(startedAt);
  }

  /**
   * Validates the start and end times of a practice run against its parent session.
   *
   * @throws DomainException {@code 400 TIMESTAMP_ORDER} when {@code sessionStartedAt <=
   *     runStartedAt < runEndedAt} does not hold; {@code 400 TIMESTAMP_IN_FUTURE} when either
   *     timestamp exceeds the configured future tolerance
   */
  public void validateRun(Instant sessionStartedAt, Instant runStartedAt, Instant runEndedAt) {
    Objects.requireNonNull(sessionStartedAt, "sessionStartedAt");
    Objects.requireNonNull(runStartedAt, "runStartedAt");
    Objects.requireNonNull(runEndedAt, "runEndedAt");
    if (runStartedAt.isBefore(sessionStartedAt) || !runEndedAt.isAfter(runStartedAt)) {
      throw new DomainException(ApiErrorCode.TIMESTAMP_ORDER);
    }
    requireNotInFuture(runStartedAt);
    requireNotInFuture(runEndedAt);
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
    Objects.requireNonNull(sessionStartedAt, "sessionStartedAt");
    Objects.requireNonNull(sessionEndedAt, "sessionEndedAt");
    if (sessionEndedAt.isBefore(sessionStartedAt)
        || (latestRunEndedAt != null && sessionEndedAt.isBefore(latestRunEndedAt))) {
      throw new DomainException(ApiErrorCode.TIMESTAMP_ORDER);
    }
    requireNotInFuture(sessionEndedAt);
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
