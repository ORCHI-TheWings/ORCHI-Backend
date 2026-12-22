package com.thewings.orchi.support;

import com.thewings.orchi.infra.s3.StorageProperties;
import java.util.Objects;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

/**
 * Test-only helper for seeding objects directly into MinIO without going through presigned URLs.
 *
 * <p>Typical use:
 *
 * <pre>{@code
 * StorageFixtures storage = new StorageFixtures(s3Client, storageProperties);
 * storage.put("exports/sample.pdf", pdfBytes, "application/pdf");
 * }</pre>
 */
public final class StorageFixtures {

  private final S3Client s3;
  private final String bucket;

  /** Creates fixtures backed by {@code s3} and the bucket in {@code properties}. */
  public StorageFixtures(S3Client s3, StorageProperties properties) {
    this(s3, Objects.requireNonNull(properties, "properties").bucket());
  }

  /** Creates fixtures backed by {@code s3} and {@code bucket}. */
  public StorageFixtures(S3Client s3, String bucket) {
    this.s3 = Objects.requireNonNull(s3, "s3");
    this.bucket = Objects.requireNonNull(bucket, "bucket");
  }

  /** Uploads {@code bytes} directly to {@code key} with {@code contentType}. */
  public void put(String key, byte[] bytes, String contentType) {
    Objects.requireNonNull(key, "key");
    Objects.requireNonNull(bytes, "bytes");
    Objects.requireNonNull(contentType, "contentType");
    s3.putObject(
        PutObjectRequest.builder()
            .bucket(bucket)
            .key(key)
            .contentType(contentType)
            .contentLength((long) bytes.length)
            .build(),
        RequestBody.fromBytes(bytes));
  }
}
