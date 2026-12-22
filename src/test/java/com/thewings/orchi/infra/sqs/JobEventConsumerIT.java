package com.thewings.orchi.infra.sqs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doAnswer;

import com.thewings.orchi.common.id.Ids;
import com.thewings.orchi.jobs.JobService;
import com.thewings.orchi.jobs.JobStatus;
import com.thewings.orchi.jobs.JobType;
import com.thewings.orchi.jobs.ProcessingJob;
import com.thewings.orchi.jobs.transport.JobEventCodec;
import com.thewings.orchi.jobs.transport.JobEventConsumer;
import com.thewings.orchi.jobs.transport.JobQueue;
import com.thewings.orchi.jobs.transport.QueueMessage;
import com.thewings.orchi.jobs.transport.QueueRole;
import com.thewings.orchi.support.AuthFixtures;
import com.thewings.orchi.support.AuthFixtures.Account;
import com.thewings.orchi.support.IntegrationTestBase;
import com.thewings.orchi.support.OrgFixtures;
import com.thewings.orchi.support.QueueTestSupport;
import com.thewings.orchi.support.QueueTestSupport.QueueCounts;
import com.thewings.orchi.support.ScoreFixtures;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import software.amazon.awssdk.services.sqs.SqsClient;
import tools.jackson.databind.ObjectMapper;

/**
 * AT-80 and malformed-event tests for {@link JobEventConsumer} against ElasticMQ (2-second event
 * visibility timeout).
 */
class JobEventConsumerIT extends IntegrationTestBase {

  private static final String WORKER_VERSION = "orchi-ai-worker/0.2.0 recognition/0.1.0";

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper objectMapper;
  @Autowired JdbcTemplate jdbc;
  @Autowired JobEventCodec codec;
  @MockitoSpyBean JobService jobService;

  private AuthFixtures auth;
  private OrgFixtures org;
  private ScoreFixtures scores;
  private SqsClient sqsClient;
  private JobQueue jobQueue;
  private RecordingJobQueue recordingQueue;
  private JobEventConsumer consumer;

  @BeforeEach
  void setUp() {
    auth = new AuthFixtures(mvc, objectMapper);
    org = new OrgFixtures(mvc, objectMapper);
    scores = new ScoreFixtures(mvc, objectMapper);
    sqsClient = QueueTestSupport.sqsClient();
    jobQueue = QueueTestSupport.jobQueue(sqsClient);
    QueueTestSupport.purgeAll(sqsClient);
    recordingQueue = new RecordingJobQueue(jobQueue);
    consumer = new JobEventConsumer(recordingQueue, codec, jobService, Duration.ofSeconds(1));
  }

  @AfterEach
  void tearDown() {
    if (sqsClient != null) {
      sqsClient.close();
    }
  }

  /**
   * AT-80: consumer deletes valid, malformed, and unknown-job events after handling (verified per
   * message), while leaving the message whose {@code onEvent} threw a transient exception for
   * redelivery.
   */
  @Test
  void deletesOnlyAfterSuccessfulProcessing() throws Exception {
    Account leader = auth.newAccount("at80-leader");
    UUID v1 = createDraftVersion(leader);
    UUID v2 = createDraftVersion(leader);
    ProcessingJob j1 = jobService.submit(JobType.RECOGNITION, v1, null);
    ProcessingJob j2 = jobService.submit(JobType.RECOGNITION, v2, null);

    AtomicBoolean failedOnce = new AtomicBoolean(false);
    doAnswer(
            invocation -> {
              if (failedOnce.compareAndSet(false, true)) {
                throw new RuntimeException("transient DB error");
              }
              return invocation.callRealMethod();
            })
        .when(jobService)
        .onEvent(argThat(event -> event != null && event.jobId().equals(j2.getId())));

    String event1J1 = startedEventJson(j1.getId(), v1, 1);
    String event2J2 = startedEventJson(j2.getId(), v2, 1);
    String event3Malformed = "{\"x\":1}";
    String event4UnknownJob = startedEventJson(Ids.next(), v1, 1);

    // Enqueue: 1) J1 STARTED(1), 2) J2 STARTED(1), 3) malformed {"x":1}, 4) unknown jobId STARTED.
    jobQueue.send(QueueRole.EVENTS, event1J1, 0);
    jobQueue.send(QueueRole.EVENTS, event2J2, 0);
    jobQueue.send(QueueRole.EVENTS, event3Malformed, 0);
    jobQueue.send(QueueRole.EVENTS, event4UnknownJob, 0);

    // First poll: processes 1, 3, 4 (deleted) and leaves 2 in-flight due to RuntimeException.
    consumer.pollOnce();

    assertThat(jobService.get(j1.getId()).getStatus()).isEqualTo(JobStatus.RUNNING);
    assertThat(jobService.get(j2.getId()).getStatus()).isEqualTo(JobStatus.QUEUED);
    assertThat(recordingQueue.deletedBodies())
        .containsExactlyInAnyOrder(event1J1, event3Malformed, event4UnknownJob);
    assertThat(recordingQueue.deletedBodies()).doesNotContain(event2J2);
    QueueCounts afterFirst = QueueTestSupport.counts(sqsClient, QueueRole.EVENTS);
    assertThat(afterFirst.visible()).isZero();
    assertThat(afterFirst.notVisible()).isEqualTo(1);

    // Wait 3 seconds (> 2s visibility timeout) and poll again -> only event 2 is redelivered.
    recordingQueue.clearRoundTracking();
    Thread.sleep(3_000L);
    consumer.pollOnce();

    assertThat(recordingQueue.receivedBodies()).containsExactly(event2J2);
    assertThat(recordingQueue.deletedBodies()).containsExactly(event2J2);
    assertThat(jobService.get(j2.getId()).getStatus()).isEqualTo(JobStatus.RUNNING);
    assertThat(jobService.get(j2.getId()).getAttempt()).isEqualTo(1);
    QueueCounts afterSecond = QueueTestSupport.counts(sqsClient, QueueRole.EVENTS);
    assertThat(afterSecond.visible()).isZero();
    assertThat(afterSecond.notVisible()).isZero();
  }

  /**
   * Malformed events (invalid JSON, wrong schemaVersion, missing workerVersion or startedAt) are
   * logged and deleted immediately rather than redelivered forever.
   */
  @Test
  void discardsMalformedEventsWithoutRedelivery() {
    UUID jobId = Ids.next();
    UUID versionId = Ids.next();

    String badJson = "not-json{";
    String missingWorkerVersion = eventJsonMissingField(jobId, versionId, "workerVersion");
    String missingStartedAt = eventJsonMissingField(jobId, versionId, "startedAt");
    String wrongSchema =
        "{\"schemaVersion\":1,\"eventId\":\""
            + Ids.next()
            + "\",\"eventType\":\"STARTED\",\"jobId\":\""
            + jobId
            + "\",\"jobType\":\"RECOGNITION\",\"versionId\":\""
            + versionId
            + "\",\"attempt\":1,\"workerVersion\":\"w/1\",\"startedAt\":\""
            + NOW
            + "\",\"occurredAt\":\""
            + NOW
            + "\"}";

    jobQueue.send(QueueRole.EVENTS, badJson, 0);
    jobQueue.send(QueueRole.EVENTS, missingWorkerVersion, 0);
    jobQueue.send(QueueRole.EVENTS, missingStartedAt, 0);
    jobQueue.send(QueueRole.EVENTS, wrongSchema, 0);

    consumer.pollOnce();

    assertThat(recordingQueue.deletedBodies())
        .containsExactlyInAnyOrder(badJson, missingWorkerVersion, missingStartedAt, wrongSchema);
    QueueCounts counts = QueueTestSupport.counts(sqsClient, QueueRole.EVENTS);
    assertThat(counts.visible()).isZero();
    assertThat(counts.notVisible()).isZero();
  }

  private UUID createDraftVersion(Account leader) {
    UUID groupId = org.createOrchestra(leader, "AT80-" + Ids.next());
    UUID scoreId = scores.createScore(leader, groupId, "Score-" + Ids.next());
    UUID versionId = Ids.next();
    jdbc.update(
        "INSERT INTO score_version"
            + " (version_id, score_id, created_by, version_status, created_at, status_changed_at)"
            + " VALUES (?, ?, ?, 'DRAFT', ?, ?)",
        versionId,
        scoreId,
        leader.userId(),
        Timestamp.from(NOW),
        Timestamp.from(NOW));
    return versionId;
  }

  private String startedEventJson(UUID jobId, UUID versionId, int attempt) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("schemaVersion", 2);
    body.put("eventId", Ids.next().toString());
    body.put("eventType", "STARTED");
    body.put("jobId", jobId.toString());
    body.put("jobType", "RECOGNITION");
    body.put("versionId", versionId.toString());
    body.put("attempt", attempt);
    body.put("workerVersion", WORKER_VERSION);
    body.put("startedAt", NOW.toString());
    body.put("occurredAt", NOW.toString());
    return objectMapper.writeValueAsString(body);
  }

  private String eventJsonMissingField(UUID jobId, UUID versionId, String omitField) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("schemaVersion", 2);
    body.put("eventId", Ids.next().toString());
    body.put("eventType", "STARTED");
    body.put("jobId", jobId.toString());
    body.put("jobType", "RECOGNITION");
    body.put("versionId", versionId.toString());
    body.put("attempt", 1);
    body.put("workerVersion", WORKER_VERSION);
    body.put("startedAt", NOW.toString());
    body.put("occurredAt", NOW.toString());
    body.remove(omitField);
    return objectMapper.writeValueAsString(body);
  }

  private static final class RecordingJobQueue implements JobQueue {

    private final JobQueue delegate;
    private final Map<String, QueueMessage> byReceipt = new ConcurrentHashMap<>();
    private final List<String> receivedBodies = new CopyOnWriteArrayList<>();
    private final List<String> deletedBodies = new CopyOnWriteArrayList<>();

    private RecordingJobQueue(JobQueue delegate) {
      this.delegate = delegate;
    }

    @Override
    public void send(QueueRole queue, String body, int delaySeconds) {
      delegate.send(queue, body, delaySeconds);
    }

    @Override
    public List<QueueMessage> receive(QueueRole queue, int max, Duration wait) {
      List<QueueMessage> messages = delegate.receive(queue, max, wait);
      for (QueueMessage message : messages) {
        byReceipt.put(message.receiptHandle(), message);
        receivedBodies.add(message.body());
      }
      return messages;
    }

    @Override
    public void delete(QueueRole queue, String receiptHandle) {
      delegate.delete(queue, receiptHandle);
      QueueMessage message = byReceipt.get(receiptHandle);
      if (message != null) {
        deletedBodies.add(message.body());
      }
    }

    List<String> receivedBodies() {
      return new ArrayList<>(receivedBodies);
    }

    List<String> deletedBodies() {
      return new ArrayList<>(deletedBodies);
    }

    void clearRoundTracking() {
      receivedBodies.clear();
      deletedBodies.clear();
    }
  }
}
