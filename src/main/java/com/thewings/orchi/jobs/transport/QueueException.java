package com.thewings.orchi.jobs.transport;

/** Unchecked exception signaling a failure communicating with the job queue broker. */
public class QueueException extends RuntimeException {

  /** Creates a queue exception with a message and underlying cause. */
  public QueueException(String message, Throwable cause) {
    super(message, cause);
  }
}
