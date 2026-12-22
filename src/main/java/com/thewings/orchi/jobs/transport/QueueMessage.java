package com.thewings.orchi.jobs.transport;

import java.util.Objects;

/**
 * Raw message received from a {@link JobQueue}.
 *
 * @param messageId broker-assigned message identifier for logging
 * @param receiptHandle opaque handle passed back to {@link JobQueue#delete(QueueRole, String)}
 * @param body raw message body text
 */
public record QueueMessage(String messageId, String receiptHandle, String body) {

  /** Validates that required fields are present. */
  public QueueMessage {
    Objects.requireNonNull(messageId, "messageId");
    Objects.requireNonNull(receiptHandle, "receiptHandle");
    Objects.requireNonNull(body, "body");
  }
}
