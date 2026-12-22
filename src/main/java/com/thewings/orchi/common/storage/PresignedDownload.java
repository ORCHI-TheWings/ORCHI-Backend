package com.thewings.orchi.common.storage;

import java.net.URI;
import java.time.Instant;
import java.util.Objects;

/**
 * Presigned {@code GET} download URL and its expiration time.
 *
 * @param url presigned URL for downloading the object
 * @param expiresAt instant at which the signature expires
 */
public record PresignedDownload(URI url, Instant expiresAt) {

  /** Validates that both fields are non-null. */
  public PresignedDownload {
    Objects.requireNonNull(url, "url");
    Objects.requireNonNull(expiresAt, "expiresAt");
  }
}
