package com.thewings.orchi.common.storage;

import java.net.URI;
import java.time.Instant;
import java.util.Objects;

/**
 * Presigned {@code PUT} upload URL and its expiration time.
 *
 * @param url presigned URL that accepts a single {@code PUT} matching the signed headers
 * @param expiresAt instant at which the signature expires
 */
public record PresignedUpload(URI url, Instant expiresAt) {

  /** Validates that both fields are non-null. */
  public PresignedUpload {
    Objects.requireNonNull(url, "url");
    Objects.requireNonNull(expiresAt, "expiresAt");
  }
}
