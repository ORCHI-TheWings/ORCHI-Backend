package com.thewings.orchi.jobs.transport;

import com.thewings.orchi.jobs.EventResult;
import com.thewings.orchi.jobs.JobEvent;
import com.thewings.orchi.jobs.JobService;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Consumes worker {@code JobEvent} messages from {@link QueueRole#EVENTS}, decodes them with {@link
 * JobEventCodec}, and dispatches them to {@link JobService#onEvent(JobEvent)} (Contracts C8).
 *
 * <p>Malformed events (JSON syntax errors, schema mismatches, or {@link JobEvent} {@link
 * IllegalArgumentException}) and events for unknown jobs are logged and deleted so they are never
 * redelivered forever (SG14). Transient processing exceptions from {@link JobService#onEvent} leave
 * the message on the queue for redelivery after the visibility timeout expires.
 */
public class JobEventConsumer {

  private static final Logger LOG = LoggerFactory.getLogger(JobEventConsumer.class);

  /** Maximum number of messages requested per SQS receive call. */
  public static final int MAX_MESSAGES = 10;

  private final JobQueue jobQueue;
  private final JobEventCodec codec;
  private final JobService jobService;
  private final Duration eventWait;

  /** Creates a consumer polling the events queue with {@code eventWait}. */
  public JobEventConsumer(
      JobQueue jobQueue, JobEventCodec codec, JobService jobService, Duration eventWait) {
    this.jobQueue = Objects.requireNonNull(jobQueue, "jobQueue");
    this.codec = Objects.requireNonNull(codec, "codec");
    this.jobService = Objects.requireNonNull(jobService, "jobService");
    this.eventWait = Objects.requireNonNull(eventWait, "eventWait");
  }

  /**
   * Long-polls up to {@value #MAX_MESSAGES} event messages and processes each one.
   *
   * @return number of messages deleted after successful handling or discard
   */
  public int pollOnce() {
    List<QueueMessage> messages = jobQueue.receive(QueueRole.EVENTS, MAX_MESSAGES, eventWait);
    int deleted = 0;
    for (QueueMessage message : messages) {
      if (processMessage(message)) {
        deleted++;
      }
    }
    return deleted;
  }

  private boolean processMessage(QueueMessage message) {
    JobEvent event;
    try {
      event = codec.decode(message.body());
    } catch (IllegalArgumentException exception) {
      LOG.warn(
          "Discarding malformed job event message {}: {}",
          message.messageId(),
          exception.getMessage());
      return safeDelete(message);
    }

    EventResult result;
    try {
      result = jobService.onEvent(event);
    } catch (RuntimeException exception) {
      LOG.warn(
          "Failed to process job event message {} for job {} (eventType={}, attempt={});"
              + " leaving on queue for redelivery",
          message.messageId(),
          event.jobId(),
          event.eventType(),
          event.attempt(),
          exception);
      return false;
    }

    if (result == EventResult.UNKNOWN_JOB) {
      LOG.warn(
          "Discarding job event message {} for unknown job {} (eventType={}, attempt={})",
          message.messageId(),
          event.jobId(),
          event.eventType(),
          event.attempt());
    }
    return safeDelete(message);
  }

  private boolean safeDelete(QueueMessage message) {
    try {
      jobQueue.delete(QueueRole.EVENTS, message.receiptHandle());
      return true;
    } catch (RuntimeException exception) {
      LOG.warn(
          "Failed to delete processed job event message {}; it may be redelivered",
          message.messageId(),
          exception);
      return false;
    }
  }
}
