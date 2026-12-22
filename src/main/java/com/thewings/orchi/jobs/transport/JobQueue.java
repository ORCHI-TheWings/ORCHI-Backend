package com.thewings.orchi.jobs.transport;

import java.time.Duration;
import java.util.List;

/**
 * Port for sending job requests and receiving or deleting worker events (Contracts C8).
 *
 * <p>Domain transport components depend only on this interface; the AWS SDK v2 SQS adapter lives in
 * {@code infra.sqs}.
 */
public interface JobQueue {

  /**
   * Sends a message body to {@code queue} with an optional delivery delay.
   *
   * @param queue target logical queue
   * @param body serialized message body
   * @param delaySeconds delivery delay in seconds ({@code 0..900})
   */
  void send(QueueRole queue, String body, int delaySeconds);

  /**
   * Long-polls {@code queue} for up to {@code max} messages, waiting up to {@code wait}.
   *
   * @param queue logical queue to poll
   * @param max maximum number of messages to return ({@code 1..10})
   * @param wait maximum long-poll wait duration ({@code 0s..20s})
   * @return received messages, or an empty list if none arrived
   */
  List<QueueMessage> receive(QueueRole queue, int max, Duration wait);

  /**
   * Permanently deletes a processed message from {@code queue}.
   *
   * @param queue logical queue from which the message was received
   * @param receiptHandle receipt handle from {@link QueueMessage#receiptHandle()}
   */
  void delete(QueueRole queue, String receiptHandle);
}
