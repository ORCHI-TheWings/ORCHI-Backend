package com.thewings.orchi.practice;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Practice session timing settings under {@code orchi.practice.*}.
 *
 * @param futureTolerance maximum allowed offset into the future for client-supplied practice
 *     timestamps relative to the server clock (default {@code 5m})
 * @param staleAfter elapsed duration after {@code startedAt} before an {@code IN_PROGRESS} session
 *     is considered stale and eligible for server-side {@code ABORTED} cleanup (default {@code
 *     12h})
 */
@Validated
@ConfigurationProperties("orchi.practice")
public record PracticeProperties(
    @DefaultValue("5m") @NotNull Duration futureTolerance,
    @DefaultValue("12h") @NotNull Duration staleAfter) {

  /** Validates that {@code futureTolerance} is zero or positive. */
  @AssertTrue(message = "futureTolerance must not be negative")
  public boolean isFutureToleranceNonNegative() {
    return futureTolerance == null || !futureTolerance.isNegative();
  }

  /** Validates that {@code staleAfter} is strictly positive. */
  @AssertTrue(message = "staleAfter must be positive")
  public boolean isStaleAfterPositive() {
    return staleAfter == null || (!staleAfter.isNegative() && !staleAfter.isZero());
  }
}
