package com.thewings.orchi.infra.s3;

import com.thewings.orchi.common.storage.ObjectInfo;
import com.thewings.orchi.common.storage.ObjectNotFoundException;
import com.thewings.orchi.common.storage.ObjectStore;
import com.thewings.orchi.common.storage.ObjectTooLargeException;
import com.thewings.orchi.common.storage.PresignedDownload;
import com.thewings.orchi.common.storage.PresignedUpload;
import com.thewings.orchi.common.storage.StorageException;
import jakarta.annotation.PostConstruct;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URISyntaxException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.BucketAlreadyExistsException;
import software.amazon.awssdk.services.s3.model.BucketAlreadyOwnedByYouException;
import software.amazon.awssdk.services.s3.model.CopyObjectRequest;
import software.amazon.awssdk.services.s3.model.CreateBucketRequest;
import software.amazon.awssdk.services.s3.model.Delete;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectsRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectsResponse;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadBucketRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Response;
import software.amazon.awssdk.services.s3.model.NoSuchBucketException;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.ObjectIdentifier;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.S3Object;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedGetObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedPutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest;

/**
 * {@link ObjectStore} backed by an S3-compatible server (MinIO in local and MVP deployments).
 *
 * <p>Ensures the configured bucket exists when the application starts.
 */
@Component
public class S3ObjectStore implements ObjectStore {

  private static final int MAX_DELETE_BATCH = 1000;
  private static final int READ_BUFFER_SIZE = 8192;
  private static final int HTTP_NOT_FOUND = 404;
  private static final int HTTP_RANGE_NOT_SATISFIABLE = 416;

  private final S3Client s3;
  private final S3Presigner presigner;
  private final String bucket;

  /** Creates an S3-backed object store for the configured bucket. */
  public S3ObjectStore(S3Client s3, S3Presigner presigner, StorageProperties properties) {
    this.s3 = Objects.requireNonNull(s3, "s3");
    this.presigner = Objects.requireNonNull(presigner, "presigner");
    this.bucket = Objects.requireNonNull(properties, "properties").bucket();
  }

  /** Creates the configured bucket if it does not already exist. */
  @PostConstruct
  public void ensureBucketExists() {
    try {
      s3.headBucket(HeadBucketRequest.builder().bucket(bucket).build());
    } catch (NoSuchBucketException exception) {
      createBucketIfAbsent();
    } catch (S3Exception exception) {
      if (exception.statusCode() == HTTP_NOT_FOUND) {
        createBucketIfAbsent();
      } else {
        throw new StorageException("Failed to verify bucket: " + bucket, exception);
      }
    } catch (SdkException exception) {
      throw new StorageException("Failed to verify bucket: " + bucket, exception);
    }
  }

  @Override
  public PresignedUpload presignPut(
      String key, String contentType, long contentLength, Duration ttl) {
    requireKey(key);
    Objects.requireNonNull(contentType, "contentType");
    Objects.requireNonNull(ttl, "ttl");
    if (contentLength < 0) {
      throw new IllegalArgumentException("contentLength must not be negative");
    }
    try {
      PutObjectRequest putRequest =
          PutObjectRequest.builder()
              .bucket(bucket)
              .key(key)
              .contentType(contentType)
              .contentLength(contentLength)
              .build();
      PutObjectPresignRequest presignRequest =
          PutObjectPresignRequest.builder()
              .signatureDuration(ttl)
              .putObjectRequest(putRequest)
              .build();
      PresignedPutObjectRequest presigned = presigner.presignPutObject(presignRequest);
      return new PresignedUpload(presigned.url().toURI(), presigned.expiration());
    } catch (URISyntaxException | SdkException exception) {
      throw new StorageException("Failed to presign PUT for key: " + key, exception);
    }
  }

  @Override
  public PresignedDownload presignGet(String key, Duration ttl) {
    requireKey(key);
    Objects.requireNonNull(ttl, "ttl");
    try {
      GetObjectRequest getRequest = GetObjectRequest.builder().bucket(bucket).key(key).build();
      GetObjectPresignRequest presignRequest =
          GetObjectPresignRequest.builder()
              .signatureDuration(ttl)
              .getObjectRequest(getRequest)
              .build();
      PresignedGetObjectRequest presigned = presigner.presignGetObject(presignRequest);
      return new PresignedDownload(presigned.url().toURI(), presigned.expiration());
    } catch (URISyntaxException | SdkException exception) {
      throw new StorageException("Failed to presign GET for key: " + key, exception);
    }
  }

  @Override
  public Optional<ObjectInfo> head(String key) {
    requireKey(key);
    try {
      HeadObjectResponse response =
          s3.headObject(HeadObjectRequest.builder().bucket(bucket).key(key).build());
      long length = response.contentLength() == null ? 0L : response.contentLength();
      return Optional.of(new ObjectInfo(length, response.contentType()));
    } catch (NoSuchKeyException exception) {
      return Optional.empty();
    } catch (S3Exception exception) {
      if (exception.statusCode() == HTTP_NOT_FOUND) {
        return Optional.empty();
      }
      throw new StorageException("Failed to head object: " + key, exception);
    } catch (SdkException exception) {
      throw new StorageException("Failed to head object: " + key, exception);
    }
  }

  @Override
  public byte[] readRange(String key, long offset, int length) {
    requireKey(key);
    if (offset < 0) {
      throw new IllegalArgumentException("offset must not be negative");
    }
    if (length < 0) {
      throw new IllegalArgumentException("length must not be negative");
    }
    if (length == 0) {
      if (head(key).isEmpty()) {
        throw new ObjectNotFoundException(key, null);
      }
      return new byte[0];
    }
    long endInclusive = offset + (long) length - 1L;
    String range = "bytes=" + offset + "-" + endInclusive;
    GetObjectRequest request =
        GetObjectRequest.builder().bucket(bucket).key(key).range(range).build();
    try (ResponseInputStream<GetObjectResponse> stream = s3.getObject(request)) {
      return stream.readAllBytes();
    } catch (NoSuchKeyException exception) {
      throw new ObjectNotFoundException(key, exception);
    } catch (S3Exception exception) {
      if (exception.statusCode() == HTTP_NOT_FOUND) {
        throw new ObjectNotFoundException(key, exception);
      }
      if (exception.statusCode() == HTTP_RANGE_NOT_SATISFIABLE) {
        return new byte[0];
      }
      throw new StorageException("Failed to read range of object: " + key, exception);
    } catch (IOException | SdkException exception) {
      throw new StorageException("Failed to read range of object: " + key, exception);
    }
  }

  @Override
  public byte[] read(String key, long maxBytes) {
    requireKey(key);
    if (maxBytes < 0) {
      throw new IllegalArgumentException("maxBytes must not be negative");
    }
    GetObjectRequest request = GetObjectRequest.builder().bucket(bucket).key(key).build();
    try (ResponseInputStream<GetObjectResponse> stream = s3.getObject(request)) {
      Long contentLength = stream.response().contentLength();
      if (contentLength != null && contentLength > maxBytes) {
        stream.abort();
        throw new ObjectTooLargeException(key, maxBytes);
      }
      return readBounded(stream, key, maxBytes);
    } catch (ObjectTooLargeException exception) {
      throw exception;
    } catch (NoSuchKeyException exception) {
      throw new ObjectNotFoundException(key, exception);
    } catch (S3Exception exception) {
      if (exception.statusCode() == HTTP_NOT_FOUND) {
        throw new ObjectNotFoundException(key, exception);
      }
      throw new StorageException("Failed to read object: " + key, exception);
    } catch (IOException | SdkException exception) {
      throw new StorageException("Failed to read object: " + key, exception);
    }
  }

  @Override
  public List<String> listKeys(String prefix) {
    Objects.requireNonNull(prefix, "prefix");
    List<String> keys = new ArrayList<>();
    try {
      ListObjectsV2Request request =
          ListObjectsV2Request.builder().bucket(bucket).prefix(prefix).build();
      for (ListObjectsV2Response page : s3.listObjectsV2Paginator(request)) {
        for (S3Object object : page.contents()) {
          keys.add(object.key());
        }
      }
      return List.copyOf(keys);
    } catch (SdkException exception) {
      throw new StorageException("Failed to list keys for prefix: " + prefix, exception);
    }
  }

  @Override
  public void copy(String sourceKey, String targetKey) {
    requireKey(sourceKey);
    requireKey(targetKey);
    try {
      s3.copyObject(
          CopyObjectRequest.builder()
              .sourceBucket(bucket)
              .sourceKey(sourceKey)
              .destinationBucket(bucket)
              .destinationKey(targetKey)
              .build());
    } catch (NoSuchKeyException exception) {
      throw new ObjectNotFoundException(sourceKey, exception);
    } catch (S3Exception exception) {
      if (exception.statusCode() == HTTP_NOT_FOUND) {
        throw new ObjectNotFoundException(sourceKey, exception);
      }
      throw new StorageException(
          "Failed to copy object '%s' to '%s'".formatted(sourceKey, targetKey), exception);
    } catch (SdkException exception) {
      throw new StorageException(
          "Failed to copy object '%s' to '%s'".formatted(sourceKey, targetKey), exception);
    }
  }

  @Override
  public void delete(String key) {
    requireKey(key);
    try {
      s3.deleteObject(DeleteObjectRequest.builder().bucket(bucket).key(key).build());
    } catch (SdkException exception) {
      throw new StorageException("Failed to delete object: " + key, exception);
    }
  }

  @Override
  public void deleteAll(Collection<String> keys) {
    Objects.requireNonNull(keys, "keys");
    if (keys.isEmpty()) {
      return;
    }
    List<ObjectIdentifier> batch = new ArrayList<>(Math.min(keys.size(), MAX_DELETE_BATCH));
    for (String key : keys) {
      requireKey(key);
      batch.add(ObjectIdentifier.builder().key(key).build());
      if (batch.size() == MAX_DELETE_BATCH) {
        deleteBatch(batch);
        batch.clear();
      }
    }
    if (!batch.isEmpty()) {
      deleteBatch(batch);
    }
  }

  @Override
  public void deletePrefix(String prefix) {
    if (prefix == null || prefix.isBlank()) {
      throw new IllegalArgumentException("prefix must not be blank");
    }
    List<String> keys = listKeys(prefix);
    deleteAll(keys);
  }

  private void createBucketIfAbsent() {
    try {
      s3.createBucket(CreateBucketRequest.builder().bucket(bucket).build());
    } catch (BucketAlreadyOwnedByYouException | BucketAlreadyExistsException ignored) {
      // Another instance created the bucket concurrently.
    } catch (SdkException exception) {
      throw new StorageException("Failed to create bucket: " + bucket, exception);
    }
  }

  private void deleteBatch(List<ObjectIdentifier> identifiers) {
    try {
      DeleteObjectsResponse response =
          s3.deleteObjects(
              DeleteObjectsRequest.builder()
                  .bucket(bucket)
                  .delete(Delete.builder().objects(identifiers).quiet(true).build())
                  .build());
      if (response.hasErrors() && !response.errors().isEmpty()) {
        throw new StorageException(
            "Failed to delete %d objects from bucket %s"
                .formatted(response.errors().size(), bucket));
      }
    } catch (SdkException exception) {
      throw new StorageException(
          "Failed to batch-delete objects from bucket: " + bucket, exception);
    }
  }

  private static byte[] readBounded(
      ResponseInputStream<GetObjectResponse> stream, String key, long maxBytes) throws IOException {
    ByteArrayOutputStream output = new ByteArrayOutputStream();
    byte[] buffer = new byte[READ_BUFFER_SIZE];
    long total = 0L;
    int read;
    while ((read = stream.read(buffer)) != -1) {
      total += read;
      if (total > maxBytes) {
        stream.abort();
        throw new ObjectTooLargeException(key, maxBytes);
      }
      output.write(buffer, 0, read);
    }
    return output.toByteArray();
  }

  private static void requireKey(String key) {
    if (key == null || key.isBlank()) {
      throw new IllegalArgumentException("key must not be blank");
    }
  }
}
