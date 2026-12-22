package com.thewings.orchi.score.file;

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
 * Score file upload limits, {@code orchi.upload.*}.
 *
 * <p>PDF uploads are disabled by default ({@code allowedContentTypes} defaults to {@code
 * image/jpeg, image/png}, D4). When PDF uploads are enabled, {@code maxPdfBytes} enforces the byte
 * size limit while the PDF page-count limit (≤ 30 pages) is checked during recognition.
 *
 * @param maxFiles maximum number of files per score version (default {@code 1})
 * @param allowedContentTypes allowed MIME types, case-insensitive (default {@code image/jpeg},
 *     {@code image/png})
 * @param maxBytes maximum size per uploaded image file (default {@code 15MB})
 * @param maxPdfBytes maximum size per uploaded PDF file ({@code application/pdf}, default {@code
 *     50MB})
 */
@Validated
@ConfigurationProperties("orchi.upload")
public record UploadProperties(
    @DefaultValue("1") @Min(1) int maxFiles,
    @DefaultValue({"image/jpeg", "image/png"}) @NotEmpty Set<String> allowedContentTypes,
    @DefaultValue("15MB") @NotNull DataSize maxBytes,
    @DefaultValue("50MB") @NotNull DataSize maxPdfBytes) {

  /** Normalizes allowed content types to lower-case and makes the set unmodifiable. */
  public UploadProperties {
    allowedContentTypes =
        allowedContentTypes == null
            ? Set.of()
            : allowedContentTypes.stream()
                .map(type -> type.trim().toLowerCase(Locale.ROOT))
                .collect(Collectors.toUnmodifiableSet());
  }

  /** Returns the maximum allowed byte size for the normalized {@code contentType}. */
  public long maxBytesFor(String contentType) {
    return "application/pdf".equals(contentType) ? maxPdfBytes.toBytes() : maxBytes.toBytes();
  }

  /** Validates that {@code maxBytes} is strictly positive. */
  @AssertTrue(message = "maxBytes must be positive")
  public boolean isMaxBytesPositive() {
    return maxBytes == null || maxBytes.toBytes() > 0L;
  }

  /** Validates that {@code maxPdfBytes} is strictly positive. */
  @AssertTrue(message = "maxPdfBytes must be positive")
  public boolean isMaxPdfBytesPositive() {
    return maxPdfBytes == null || maxPdfBytes.toBytes() > 0L;
  }
}
