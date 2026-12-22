package com.thewings.orchi.infra.sqs;

import com.thewings.orchi.jobs.transport.JobQueue;
import com.thewings.orchi.jobs.transport.QueueException;
import com.thewings.orchi.jobs.transport.QueueMessage;
import com.thewings.orchi.jobs.transport.QueueRole;
import java.time.Duration;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.DeleteMessageRequest;
import software.amazon.awssdk.services.sqs.model.GetQueueUrlRequest;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageRequest;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageResponse;
import software.amazon.awssdk.services.sqs.model.SendMessageRequest;

/**
 * {@link JobQueue} backed by AWS SDK v2 {@link SqsClient} (Amazon SQS or ElasticMQ, Contracts C8,
 * D17).
 *
 * <p>Queue URLs are resolved lazily via {@code GetQueueUrl} and cached per {@link QueueRole} so the
 * backend can start even while the AI queue broker is temporarily unreachable or while unused
 * queues (such as the restoration queue in MVP direct mode) are absent.
 */
public class SqsJobQueue implements JobQueue {

  private static final int MAX_DELAY_SECONDS = 900;
  private static final int MAX_RECEIVE_MESSAGES = 10;
  private static final int MAX_WAIT_SECONDS = 20;

  private final SqsClient sqs;
  private final Map<QueueRole, String> queueNames;
  private final ConcurrentHashMap<QueueRole, String> queueUrls = new ConcurrentHashMap<>();

  /** Creates an SQS queue adapter using the queue names in {@code queues}. */
  public SqsJobQueue(SqsClient sqs, AiProperties.Queues queues) {
    this(sqs, Objects.requireNonNull(queues, "queues").asRoleMap());
  }

  /** Creates an SQS queue adapter backed by {@code sqs} and {@code queueNames}. */
  public SqsJobQueue(SqsClient sqs, Map<QueueRole, String> queueNames) {
    this.sqs = Objects.requireNonNull(sqs, "sqs");
    Objects.requireNonNull(queueNames, "queueNames");
    Map<QueueRole, String> copy = new EnumMap<>(QueueRole.class);
    copy.putAll(queueNames);
    this.queueNames = Map.copyOf(copy);
  }

  @Override
  public void send(QueueRole queue, String body, int delaySeconds) {
    Objects.requireNonNull(queue, "queue");
    Objects.requireNonNull(body, "body");
    if (delaySeconds < 0 || delaySeconds > MAX_DELAY_SECONDS) {
      throw new IllegalArgumentException(
          "delaySeconds must be between 0 and " + MAX_DELAY_SECONDS + ": " + delaySeconds);
    }
    try {
      SendMessageRequest.Builder builder =
          SendMessageRequest.builder().queueUrl(resolveQueueUrl(queue)).messageBody(body);
      if (delaySeconds > 0) {
        builder.delaySeconds(delaySeconds);
      }
      sqs.sendMessage(builder.build());
    } catch (SdkException exception) {
      throw new QueueException("Failed to send message to queue " + queue, exception);
    }
  }

  @Override
  public List<QueueMessage> receive(QueueRole queue, int max, Duration wait) {
    Objects.requireNonNull(queue, "queue");
    Objects.requireNonNull(wait, "wait");
    if (max < 1 || max > MAX_RECEIVE_MESSAGES) {
      throw new IllegalArgumentException(
          "max must be between 1 and " + MAX_RECEIVE_MESSAGES + ": " + max);
    }
    if (wait.isNegative() || wait.toSeconds() > MAX_WAIT_SECONDS) {
      throw new IllegalArgumentException(
          "wait must be between 0s and " + MAX_WAIT_SECONDS + "s: " + wait);
    }
    int waitSeconds = Math.toIntExact(wait.toSeconds());
    try {
      ReceiveMessageResponse response =
          sqs.receiveMessage(
              ReceiveMessageRequest.builder()
                  .queueUrl(resolveQueueUrl(queue))
                  .maxNumberOfMessages(max)
                  .waitTimeSeconds(waitSeconds)
                  .build());
      return response.messages().stream()
          .map(
              message ->
                  new QueueMessage(message.messageId(), message.receiptHandle(), message.body()))
          .toList();
    } catch (SdkException exception) {
      throw new QueueException("Failed to receive messages from queue " + queue, exception);
    }
  }

  @Override
  public void delete(QueueRole queue, String receiptHandle) {
    Objects.requireNonNull(queue, "queue");
    Objects.requireNonNull(receiptHandle, "receiptHandle");
    try {
      sqs.deleteMessage(
          DeleteMessageRequest.builder()
              .queueUrl(resolveQueueUrl(queue))
              .receiptHandle(receiptHandle)
              .build());
    } catch (SdkException exception) {
      throw new QueueException("Failed to delete message from queue " + queue, exception);
    }
  }

  private String resolveQueueUrl(QueueRole role) {
    String queueName = queueNames.get(role);
    if (queueName == null || queueName.isBlank()) {
      throw new IllegalStateException("No queue name configured for role " + role);
    }
    return queueUrls.computeIfAbsent(
        role,
        key ->
            sqs.getQueueUrl(GetQueueUrlRequest.builder().queueName(queueName).build()).queueUrl());
  }
}
