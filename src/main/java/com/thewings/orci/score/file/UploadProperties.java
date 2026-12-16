package com.thewings.orci.score.file;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;
import org.springframework.validation.annotation.Validated;

/**
 * Score file upload limits, {@code orci.upload.*}.
 *
 * @param maxFiles maximum number of files per score version (default {@code 1})
 * @param allowedContentTypes allowed MIME types, case-insensitive (default {@code image/jpeg},
 *     {@code image/png})
 * @param maxBytes maximum size per uploaded file (default {@code 15MB})
 */
@Validated
@ConfigurationProperties("orci.upload")
public record UploadProperties(
    @DefaultValue("1") @Min(1) int maxFiles,
    @DefaultValue({"image/jpeg", "image/png"}) @NotEmpty Set<String> allowedContentTypes,
    @DefaultValue("15MB") @NotNull DataSize maxBytes) {

  /** Normalizes allowed content types to lower-case and makes the set unmodifiable. */
  public UploadProperties {
    allowedContentTypes =
        allowedContentTypes == null
            ? Set.of()
            : allowedContentTypes.stream()
                .map(type -> type.trim().toLowerCase(Locale.ROOT))
                .collect(Collectors.toUnmodifiableSet());
  }

  /** Validates that {@code maxBytes} is strictly positive. */
  @AssertTrue(message = "maxBytes must be positive")
  public boolean isMaxBytesPositive() {
    return maxBytes == null || maxBytes.toBytes() > 0L;
  }
}
