package com.thewings.orci.ops;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Retention period settings under {@code orci.retention.*}.
 *
 * @param period duration to retain discarded/superseded/withdrawn data before hard deletion
 *     (default {@code 14d})
 */
@Validated
@ConfigurationProperties("orci.retention")
public record RetentionProperties(@DefaultValue("14d") @NotNull Duration period) {

  /** Validates that {@code period} is strictly positive. */
  @AssertTrue(message = "period must be positive")
  public boolean isPeriodPositive() {
    return period == null || (!period.isNegative() && !period.isZero());
  }
}
