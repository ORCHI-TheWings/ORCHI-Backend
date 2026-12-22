package com.thewings.orchi.common.storage;

/** Thrown when an expected object does not exist in the object store. */
public class ObjectNotFoundException extends StorageException {

  private final String key;

  /** Creates an exception for the missing {@code key}. */
  public ObjectNotFoundException(String key, Throwable cause) {
    super("Object not found: " + key, cause);
    this.key = key;
  }

  /** Returns the missing object key. */
  public String key() {
    return key;
  }
}
