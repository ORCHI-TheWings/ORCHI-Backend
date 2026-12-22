package com.thewings.orchi.common.storage;

/** Thrown by {@link ObjectStore#read(String, long)} when an object exceeds the byte limit. */
public class ObjectTooLargeException extends StorageException {

  private final String key;
  private final long maxBytes;

  /** Creates an exception indicating that {@code key} exceeds {@code maxBytes}. */
  public ObjectTooLargeException(String key, long maxBytes) {
    super("Object '%s' exceeds maximum size of %d bytes".formatted(key, maxBytes));
    this.key = key;
    this.maxBytes = maxBytes;
  }

  /** Returns the key of the oversized object. */
  public String key() {
    return key;
  }

  /** Returns the allowed byte limit that was exceeded. */
  public long maxBytes() {
    return maxBytes;
  }
}
