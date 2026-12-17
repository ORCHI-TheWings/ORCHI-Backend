package com.thewings.orci.infra.sqs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doAnswer;

import com.thewings.orci.common.id.Ids;
import com.thewings.orci.jobs.JobService;
import com.thewings.orci.jobs.JobStatus;
import com.thewings.orci.jobs.JobType;
import com.thewings.orci.jobs.ProcessingJob;
import com.thewings.orci.jobs.transport.JobEventCodec;
import com.thewings.orci.jobs.transport.JobEventConsumer;
import com.thewings.orci.jobs.transport.JobQueue;
import com.thewings.orci.jobs.transport.QueueRole;
import com.thewings.orci.support.AuthFixtures;
import com.thewings.orci.support.AuthFixtures.Account;
import com.thewings.orci.support.IntegrationTestBase;
import com.thewings.orci.support.OrgFixtures;
import com.thewings.orci.support.QueueTestSupport;
import com.thewings.orci.support.QueueTestSupport.QueueCounts;
import com.thewings.orci.support.ScoreFixtures;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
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

  private static final String WORKER_VERSION = "orci-ai-worker/0.2.0 recognition/0.1.0";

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
  private JobEventConsumer consumer;

  @BeforeEach
  void setUp() {
    auth = new AuthFixtures(mvc, objectMapper);
    org = new OrgFixtures(mvc, objectMapper);
    scores = new ScoreFixtures(mvc, objectMapper);
    sqsClient = QueueTestSupport.sqsClient();
    jobQueue = QueueTestSupport.jobQueue(sqsClient);
    QueueTestSupport.purgeAll(sqsClient);
    consumer = new JobEventConsumer(jobQueue, codec, jobService, Duration.ofSeconds(1));
  }

  @AfterEach
  void tearDown() {
    if (sqsClient != null) {
      sqsClient.close();
    }
  }

  /**
   * AT-80: consumer deletes valid, malformed, and unknown-job events after handling, while leaving
   * messages whose {@code onEvent} threw a transient exception for redelivery.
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

    // Enqueue: 1) J1 STARTED(1), 2) J2 STARTED(1), 3) malformed {"x":1}, 4) unknown jobId STARTED.
    jobQueue.send(QueueRole.EVENTS, startedEventJson(j1.getId(), v1, 1), 0);
    jobQueue.send(QueueRole.EVENTS, startedEventJson(j2.getId(), v2, 1), 0);
    jobQueue.send(QueueRole.EVENTS, "{\"x\":1}", 0);
    jobQueue.send(QueueRole.EVENTS, startedEventJson(Ids.next(), v1, 1), 0);

    // First poll: processes 1, 3, 4 (deleted) and leaves 2 in-flight due to RuntimeException.
    consumer.pollOnce();

    assertThat(jobService.get(j1.getId()).getStatus()).isEqualTo(JobStatus.RUNNING);
    assertThat(jobService.get(j2.getId()).getStatus()).isEqualTo(JobStatus.QUEUED);
    QueueCounts afterFirst = QueueTestSupport.counts(sqsClient, QueueRole.EVENTS);
    assertThat(afterFirst.visible()).isZero();
    assertThat(afterFirst.notVisible()).isEqualTo(1);

    // Wait 3 seconds (> 2s visibility timeout) and poll again -> J2 redelivered and succeeds.
    Thread.sleep(3_000L);
    consumer.pollOnce();

    assertThat(jobService.get(j2.getId()).getStatus()).isEqualTo(JobStatus.RUNNING);
    assertThat(jobService.get(j2.getId()).getAttempt()).isEqualTo(1);
    QueueCounts afterSecond = QueueTestSupport.counts(sqsClient, QueueRole.EVENTS);
    assertThat(afterSecond.visible()).isZero();
    assertThat(afterSecond.notVisible()).isZero();
  }

  /**
   * Malformed events (invalid JSON, wrong schemaVersion, missing workerVersion or startedAt, FAILED
   * without error) are logged and deleted immediately rather than redelivered forever.
   */
  @Test
  void discardsMalformedEventsWithoutRedelivery() {
    UUID jobId = Ids.next();
    UUID versionId = Ids.next();

    jobQueue.send(QueueRole.EVENTS, "not-json{", 0);
    jobQueue.send(QueueRole.EVENTS, eventJsonMissingField(jobId, versionId, "workerVersion"), 0);
    jobQueue.send(QueueRole.EVENTS, eventJsonMissingField(jobId, versionId, "startedAt"), 0);
    jobQueue.send(
        QueueRole.EVENTS,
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
            + "\"}",
        0);

    consumer.pollOnce();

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
}
