package com.thewings.orci.ops;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Operational scheduler settings under {@code orci.ops.*}.
 *
 * @param schedulingEnabled whether background ops schedulers start automatically (default {@code
 *     true})
 * @param staleSessionInterval delay between stale practice-session cleanup runs (default {@code
 *     10m})
 * @param retentionInterval delay between retention cleanup runs (default {@code 24h})
 */
@Validated
@ConfigurationProperties("orci.ops")
public record OpsProperties(
    @DefaultValue("true") boolean schedulingEnabled,
    @DefaultValue("10m") @NotNull Duration staleSessionInterval,
    @DefaultValue("24h") @NotNull Duration retentionInterval) {

  /** Validates that {@code staleSessionInterval} is strictly positive. */
  @AssertTrue(message = "staleSessionInterval must be positive")
  public boolean isStaleSessionIntervalPositive() {
    return staleSessionInterval == null
        || (!staleSessionInterval.isNegative() && !staleSessionInterval.isZero());
  }

  /** Validates that {@code retentionInterval} is strictly positive. */
  @AssertTrue(message = "retentionInterval must be positive")
  public boolean isRetentionIntervalPositive() {
    return retentionInterval == null
        || (!retentionInterval.isNegative() && !retentionInterval.isZero());
  }
}
