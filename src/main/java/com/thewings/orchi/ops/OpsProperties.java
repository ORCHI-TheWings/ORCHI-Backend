package com.thewings.orchi.ops;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Operational scheduler settings under {@code orchi.ops.*}.
 *
 * @param schedulingEnabled whether background ops schedulers start automatically (default {@code
 *     true})
 * @param staleSessionInitialDelay initial delay before the first stale practice-session cleanup run
 *     (default {@code 1m})
 * @param staleSessionInterval delay between subsequent stale practice-session cleanup runs (default
 *     {@code 10m})
 * @param retentionInitialDelay initial delay before the first retention cleanup run (default {@code
 *     5m})
 * @param retentionInterval delay between subsequent retention cleanup runs (default {@code 24h})
 */
@Validated
@ConfigurationProperties("orchi.ops")
public record OpsProperties(
    @DefaultValue("true") boolean schedulingEnabled,
    @DefaultValue("1m") @NotNull Duration staleSessionInitialDelay,
    @DefaultValue("10m") @NotNull Duration staleSessionInterval,
    @DefaultValue("5m") @NotNull Duration retentionInitialDelay,
    @DefaultValue("24h") @NotNull Duration retentionInterval) {

  /** Validates that {@code staleSessionInitialDelay} is zero or positive. */
  @AssertTrue(message = "staleSessionInitialDelay must not be negative")
  public boolean isStaleSessionInitialDelayNonNegative() {
    return staleSessionInitialDelay == null || !staleSessionInitialDelay.isNegative();
  }

  /** Validates that {@code staleSessionInterval} is strictly positive. */
  @AssertTrue(message = "staleSessionInterval must be positive")
  public boolean isStaleSessionIntervalPositive() {
    return staleSessionInterval == null
        || (!staleSessionInterval.isNegative() && !staleSessionInterval.isZero());
  }

  /** Validates that {@code retentionInitialDelay} is zero or positive. */
  @AssertTrue(message = "retentionInitialDelay must not be negative")
  public boolean isRetentionInitialDelayNonNegative() {
    return retentionInitialDelay == null || !retentionInitialDelay.isNegative();
  }

  /** Validates that {@code retentionInterval} is strictly positive. */
  @AssertTrue(message = "retentionInterval must be positive")
  public boolean isRetentionIntervalPositive() {
    return retentionInterval == null
        || (!retentionInterval.isNegative() && !retentionInterval.isZero());
  }
}
