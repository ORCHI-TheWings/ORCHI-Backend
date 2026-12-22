package com.thewings.orchi.common.storage;

/** Unchecked exception for failures while talking to the backing object store. */
public class StorageException extends RuntimeException {

  /** Creates an exception with a message. */
  public StorageException(String message) {
    super(message);
  }

  /** Creates an exception with a message and underlying cause. */
  public StorageException(String message, Throwable cause) {
    super(message, cause);
  }
}
