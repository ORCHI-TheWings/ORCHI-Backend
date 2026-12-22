package com.thewings.orchi.common.storage;

import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * Port for reading, copying, deleting and signing URLs for objects in the configured bucket.
 *
 * <p>Domain modules depend only on this interface; the S3/MinIO adapter lives in {@code infra.s3}.
 */
public interface ObjectStore {

  /**
   * Issues a presigned {@code PUT} URL bound to the given content type and exact byte length.
   *
   * @param key target object key
   * @param contentType required {@code Content-Type} header of the upload
   * @param contentLength exact byte length of the upload
   * @param ttl signature validity duration
   * @return the presigned URL and its expiration instant
   */
  PresignedUpload presignPut(String key, String contentType, long contentLength, Duration ttl);

  /**
   * Issues a presigned {@code GET} URL for downloading an object.
   *
   * @param key object key
   * @param ttl signature validity duration
   * @return the presigned URL and its expiration instant
   */
  PresignedDownload presignGet(String key, Duration ttl);

  /**
   * Reads object metadata without downloading the body.
   *
   * @param key object key
   * @return size and content type, or empty if the object does not exist
   */
  Optional<ObjectInfo> head(String key);

  /**
   * Reads up to {@code length} bytes starting at {@code offset}.
   *
   * <p>Returns fewer than {@code length} bytes if the object ends earlier, and an empty array if
   * {@code offset} is at or beyond the end of the object.
   *
   * @param key object key
   * @param offset zero-based start offset in bytes
   * @param length maximum number of bytes to read
   * @return the bytes read (at most {@code length} bytes, or empty if {@code offset} is at or past
   *     EOF)
   * @throws ObjectNotFoundException if no object exists at {@code key}
   */
  byte[] readRange(String key, long offset, int length);

  /**
   * Reads the entire object as long as its size does not exceed {@code maxBytes}.
   *
   * @param key object key
   * @param maxBytes maximum allowed size in bytes
   * @return the object contents
   * @throws ObjectNotFoundException if no object exists at {@code key}
   * @throws ObjectTooLargeException if the object is larger than {@code maxBytes}
   */
  byte[] read(String key, long maxBytes);

  /**
   * Lists all object keys starting with {@code prefix}.
   *
   * @param prefix key prefix (empty string lists all objects in the bucket)
   * @return matching object keys
   */
  List<String> listKeys(String prefix);

  /**
   * Copies an object within the bucket from {@code sourceKey} to {@code targetKey}.
   *
   * @param sourceKey existing object key
   * @param targetKey destination object key
   * @throws ObjectNotFoundException if {@code sourceKey} does not exist
   */
  void copy(String sourceKey, String targetKey);

  /**
   * Deletes a single object; deleting a missing key is a no-op.
   *
   * @param key object key
   */
  void delete(String key);

  /**
   * Deletes all objects identified by {@code keys}; missing keys are ignored.
   *
   * @param keys object keys to delete
   */
  void deleteAll(Collection<String> keys);

  /**
   * Deletes every object whose key starts with {@code prefix}.
   *
   * @param prefix key prefix
   */
  void deletePrefix(String prefix);
}
