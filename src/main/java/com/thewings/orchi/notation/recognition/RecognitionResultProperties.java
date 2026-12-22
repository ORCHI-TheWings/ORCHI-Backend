package com.thewings.orchi.notation.recognition;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;
import org.springframework.validation.annotation.Validated;

/**
 * Recognition result loading settings under {@code orchi.ai.*}.
 *
 * @param notationMaxBytes maximum allowed byte size of {@code notation.json} (default {@code 10MB},
 *     SG18)
 */
@Validated
@ConfigurationProperties("orchi.ai")
public record RecognitionResultProperties(
    @DefaultValue("10MB") @NotNull DataSize notationMaxBytes) {

  /** Returns the maximum allowed {@code notation.json} size in bytes. */
  public long maxBytes() {
    return notationMaxBytes.toBytes();
  }

  /** Validates that {@code notationMaxBytes} is strictly positive. */
  @AssertTrue(message = "notationMaxBytes must be positive")
  public boolean isNotationMaxBytesPositive() {
    return notationMaxBytes == null || notationMaxBytes.toBytes() > 0L;
  }
}
