package com.thewings.orci.infra.sqs;

import static com.thewings.orci.support.AuthFixtures.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thewings.orci.common.id.Ids;
import com.thewings.orci.jobs.JobService;
import com.thewings.orci.jobs.JobStatus;
import com.thewings.orci.jobs.JobType;
import com.thewings.orci.jobs.ProcessingJob;
import com.thewings.orci.jobs.spi.JobInputSource;
import com.thewings.orci.jobs.transport.AiRoute;
import com.thewings.orci.jobs.transport.JobQueue;
import com.thewings.orci.jobs.transport.JobRequestFactory;
import com.thewings.orci.jobs.transport.OutboxRelay;
import com.thewings.orci.jobs.transport.QueueMessage;
import com.thewings.orci.jobs.transport.QueueRole;
import com.thewings.orci.score.ScoreFile;
import com.thewings.orci.score.ScoreFileRepository;
import com.thewings.orci.support.AuthFixtures;
import com.thewings.orci.support.AuthFixtures.Account;
import com.thewings.orci.support.IntegrationTestBase;
import com.thewings.orci.support.OrgFixtures;
import com.thewings.orci.support.QueueTestSupport;
import com.thewings.orci.support.ScoreFixtures;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import software.amazon.awssdk.services.sqs.SqsClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * AT-78, AT-79 and stale-row checks for {@link OutboxRelay} against a real ElasticMQ container and
 * MinIO object store.
 */
class OutboxRelayIT extends IntegrationTestBase {

  private static final byte[] PNG_SIGNATURE =
      new byte[] {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};

  private final HttpClient http = HttpClient.newHttpClient();

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper objectMapper;
  @Autowired NamedParameterJdbcTemplate namedJdbc;
  @Autowired JdbcTemplate jdbc;
  @Autowired PlatformTransactionManager transactionManager;
  @Autowired List<JobInputSource> inputSources;
  @Autowired ScoreFileRepository scoreFiles;
  @Autowired JobService jobService;
  @Autowired Clock clock;

  private AuthFixtures auth;
  private OrgFixtures org;
  private ScoreFixtures scores;
  private SqsClient sqsClient;
  private JobQueue jobQueue;

  @BeforeEach
  void setUp() {
    auth = new AuthFixtures(mvc, objectMapper);
    org = new OrgFixtures(mvc, objectMapper);
    scores = new ScoreFixtures(mvc, objectMapper);
    sqsClient = QueueTestSupport.sqsClient();
    jobQueue = QueueTestSupport.jobQueue(sqsClient);
    QueueTestSupport.purgeAll(sqsClient);
    // Isolate from any unpublished outbox rows left by other ITs sharing the same context/DB.
    jdbc.update(
        "UPDATE job_outbox SET published_at = ? WHERE published_at IS NULL", Timestamp.from(NOW));
  }

  @AfterEach
  void tearDown() {
    if (sqsClient != null) {
      sqsClient.close();
    }
  }

  /** AT-78: relay publishes JobRequest v2 to the route's queue and honors delay_seconds. */
  @Test
  void publishesJobRequestToRouteQueue() throws Exception {
    Account leader = auth.newAccount("at78-leader");
    UUID groupId = org.createOrchestra(leader, "AT78-" + Ids.next());
    UUID score1 = scores.createScore(leader, groupId, "Score1");
    UUID score2 = scores.createScore(leader, groupId, "Score2");
    UUID v1 = createDraft(leader, score1);
    final UUID v2 = createDraft(leader, score2);

    registerPng(leader, v1, 1000);
    ScoreFile v1File = scoreFiles.findByVersionIdOrderByFileOrderAsc(v1).get(0);
    ProcessingJob j1 = jobService.latest(JobType.RECOGNITION, v1).orElseThrow();

    OutboxRelay rd = relayFor(AiRoute.DIRECT, jobQueue);
    final OutboxRelay rr = relayFor(AiRoute.RESTORE, jobQueue);

    // 1. RD.relayOnce() publishes J1's outbox row and stamps published_at.
    assertThat(rd.relayOnce()).isEqualTo(1);
    List<Map<String, Object>> j1Outbox = outboxRows(j1.getId());
    assertThat(j1Outbox).hasSize(1);
    assertThat(j1Outbox.get(0).get("published_at")).isNotNull();

    // 2. Recognition queue gets 1 exact schemaVersion 2 JobRequest; restoration queue is empty.
    List<QueueMessage> recogMessages = jobQueue.receive(QueueRole.RECOGNITION, 10, Duration.ZERO);
    List<QueueMessage> restoreMessages = jobQueue.receive(QueueRole.RESTORATION, 10, Duration.ZERO);
    assertThat(recogMessages).hasSize(1);
    assertThat(restoreMessages).isEmpty();

    JsonNode body = objectMapper.readTree(recogMessages.get(0).body());
    assertThat(body.get("schemaVersion").intValue()).isEqualTo(2);
    assertThat(body.get("jobId").asString()).isEqualTo(j1.getId().toString());
    assertThat(body.get("jobType").asString()).isEqualTo("RECOGNITION");
    assertThat(body.get("versionId").asString()).isEqualTo(v1.toString());
    assertThat(body.get("attempt").intValue()).isEqualTo(1);
    assertThat(body.get("requestedAt").asString()).isEqualTo(j1.getRequestedAt().toString());
    assertThat(body.get("requestedAt").asString()).endsWith("Z");
    assertThat(body.has("userId")).isFalse();
    assertThat(body.has("groupId")).isFalse();

    JsonNode payload = body.get("payload");
    assertThat(payload.get("mode").asString()).isEqualTo("DIRECT");
    assertThat(payload.has("restoration")).isFalse();
    assertThat(payload.has("userId")).isFalse();
    assertThat(payload.has("groupId")).isFalse();

    JsonNode sources = payload.get("sources");
    assertThat(sources.isArray()).isTrue();
    assertThat(sources).hasSize(1);
    JsonNode source = sources.get(0);
    assertThat(source.get("fileId").asString()).isEqualTo(v1File.getId().toString());
    assertThat(source.get("fileOrder").intValue()).isEqualTo(0);
    assertThat(source.get("bucket").asString()).isEqualTo("orci");
    assertThat(source.get("key").asString()).isEqualTo(v1File.getFileUri());
    assertThat(source.get("contentType").asString()).isEqualTo("image/png");
    assertThat(source.get("byteSize").longValue()).isEqualTo(1000L);

    JsonNode output = payload.get("output");
    assertThat(output.get("bucket").asString()).isEqualTo("orci");
    assertThat(output.get("prefix").asString())
        .isEqualTo("recognition/" + v1 + "/" + j1.getId() + "/1/");

    jobQueue.delete(QueueRole.RECOGNITION, recogMessages.get(0).receiptHandle());

    // 3. Register same PNG on V2 -> RR.relayOnce() sends to restoration queue with mode RESTORE.
    registerPng(leader, v2, 1000);
    ProcessingJob j2 = jobService.latest(JobType.RECOGNITION, v2).orElseThrow();
    assertThat(rr.relayOnce()).isEqualTo(1);

    List<QueueMessage> restoreForJ2 = jobQueue.receive(QueueRole.RESTORATION, 10, Duration.ZERO);
    List<QueueMessage> recogForJ2 = jobQueue.receive(QueueRole.RECOGNITION, 10, Duration.ZERO);
    assertThat(restoreForJ2).hasSize(1);
    assertThat(recogForJ2).isEmpty();

    JsonNode j2Body = objectMapper.readTree(restoreForJ2.get(0).body());
    assertThat(j2Body.get("jobId").asString()).isEqualTo(j2.getId().toString());
    assertThat(j2Body.get("payload").get("mode").asString()).isEqualTo("RESTORE");
    jobQueue.delete(QueueRole.RESTORATION, restoreForJ2.get(0).receiptHandle());

    // 4. Insert delayed retry outbox row (attempt=2, delay_seconds=1) for J1 (attempt=1, QUEUED).
    jdbc.update("UPDATE processing_job SET attempt = 1 WHERE job_id = ?", j1.getId());
    jdbc.update(
        "INSERT INTO job_outbox (outbox_id, job_id, attempt, delay_seconds, created_at)"
            + " VALUES (?, ?, 2, 1, ?)",
        Ids.next(),
        j1.getId(),
        Timestamp.from(NOW.plusSeconds(1)));

    assertThat(rd.relayOnce()).isEqualTo(1);

    // Immediately with 0s wait -> delayed message not visible yet.
    assertThat(jobQueue.receive(QueueRole.RECOGNITION, 10, Duration.ZERO)).isEmpty();

    // After 2 seconds -> message becomes visible with attempt 2 and .../2/ prefix.
    Thread.sleep(2_000L);
    List<QueueMessage> delayed = jobQueue.receive(QueueRole.RECOGNITION, 10, Duration.ZERO);
    assertThat(delayed).hasSize(1);
    JsonNode delayedBody = objectMapper.readTree(delayed.get(0).body());
    assertThat(delayedBody.get("jobId").asString()).isEqualTo(j1.getId().toString());
    assertThat(delayedBody.get("attempt").intValue()).isEqualTo(2);
    assertThat(delayedBody.get("payload").get("output").get("prefix").asString())
        .isEqualTo("recognition/" + v1 + "/" + j1.getId() + "/2/");
    jobQueue.delete(QueueRole.RECOGNITION, delayed.get(0).receiptHandle());
  }

  /** AT-79: unreachable queue swallows failure and leaves outbox row unpublished for retry. */
  @Test
  void unreachableQueueKeepsOutboxRow() throws Exception {
    Account leader = auth.newAccount("at79-leader");
    UUID groupId = org.createOrchestra(leader, "AT79-" + Ids.next());
    UUID scoreId = scores.createScore(leader, groupId, "Score");
    UUID versionId = createDraft(leader, scoreId);
    registerPng(leader, versionId, 1000);
    ProcessingJob job = jobService.latest(JobType.RECOGNITION, versionId).orElseThrow();

    try (SqsClient closedClient = QueueTestSupport.sqsClient(URI.create("http://localhost:1"))) {
      OutboxRelay r0 = relayFor(AiRoute.DIRECT, QueueTestSupport.jobQueue(closedClient));
      OutboxRelay r1 = relayFor(AiRoute.DIRECT, jobQueue);

      // 1. Closed port: no exception escapes, outbox row remains unpublished, job stays QUEUED/0.
      assertThatCode(r0::relayOnce).doesNotThrowAnyException();
      List<Map<String, Object>> beforeRows = outboxRows(job.getId());
      assertThat(beforeRows).hasSize(1);
      assertThat(beforeRows.get(0).get("published_at")).isNull();
      ProcessingJob stillQueued = jobService.get(job.getId());
      assertThat(stillQueued.getStatus()).isEqualTo(JobStatus.QUEUED);
      assertThat(stillQueued.getAttempt()).isZero();

      // 2. Healthy queue: relay publishes the row and stamps published_at.
      assertThat(r1.relayOnce()).isEqualTo(1);
      List<Map<String, Object>> afterRows = outboxRows(job.getId());
      assertThat(afterRows).hasSize(1);
      assertThat(afterRows.get(0).get("published_at")).isNotNull();

      // 3. Message arrives on recognition queue with jobId J and attempt 1.
      List<QueueMessage> messages = jobQueue.receive(QueueRole.RECOGNITION, 10, Duration.ZERO);
      assertThat(messages).hasSize(1);
      JsonNode body = objectMapper.readTree(messages.get(0).body());
      assertThat(body.get("jobId").asString()).isEqualTo(job.getId().toString());
      assertThat(body.get("attempt").intValue()).isEqualTo(1);
      jobQueue.delete(QueueRole.RECOGNITION, messages.get(0).receiptHandle());
    }
  }

  /**
   * Stale outbox rows (job no longer QUEUED or row attempt != job.attempt + 1) are marked published
   * and skipped without sending to SQS.
   */
  @Test
  void skipsStaleOutboxRowsWithoutSendingToQueue() throws Exception {
    Account leader = auth.newAccount("stale-relay-leader");
    UUID groupId = org.createOrchestra(leader, "Stale-" + Ids.next());

    // Job 1 transitions to RUNNING before relay runs.
    UUID score1 = scores.createScore(leader, groupId, "StaleRunning");
    UUID v1 = createDraft(leader, score1);
    registerPng(leader, v1, 1000);
    ProcessingJob runningJob = jobService.latest(JobType.RECOGNITION, v1).orElseThrow();
    jobService.markRunning(runningJob.getId(), NOW);

    // Job 2 is QUEUED at attempt=1, so an old attempt=1 outbox row is stale (expects attempt=2).
    UUID score2 = scores.createScore(leader, groupId, "StaleAttempt");
    final UUID v2 = createDraft(leader, score2);
    registerPng(leader, v2, 1000);
    ProcessingJob advancedJob = jobService.latest(JobType.RECOGNITION, v2).orElseThrow();
    jdbc.update("UPDATE processing_job SET attempt = 1 WHERE job_id = ?", advancedJob.getId());

    OutboxRelay relay = relayFor(AiRoute.DIRECT, jobQueue);
    assertThat(relay.relayOnce()).isZero();

    assertThat(outboxRows(runningJob.getId()).get(0).get("published_at")).isNotNull();
    assertThat(outboxRows(advancedJob.getId()).get(0).get("published_at")).isNotNull();
    assertThat(jobQueue.receive(QueueRole.RECOGNITION, 10, Duration.ZERO)).isEmpty();
  }

  private OutboxRelay relayFor(AiRoute route, JobQueue queue) {
    JobRequestFactory factory = new JobRequestFactory(inputSources, objectMapper, route, "orci");
    return new OutboxRelay(namedJdbc, transactionManager, factory, queue, clock);
  }

  private UUID createDraft(Account leader, UUID scoreId) throws Exception {
    String response =
        mvc.perform(
                post("/api/v1/scores/" + scoreId + "/score-versions")
                    .with(bearer(leader.accessToken()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{}"))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getContentAsString();
    return UUID.fromString(objectMapper.readTree(response).get("versionId").asString());
  }

  private void registerPng(Account leader, UUID versionId, int byteSize) throws Exception {
    String uploadResponse =
        mvc.perform(
                post("/api/v1/score-versions/" + versionId + "/score-files/upload-urls")
                    .with(bearer(leader.accessToken()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        "[{\"fileType\":\"IMAGE\",\"contentType\":\"image/png\","
                            + "\"byteSize\":"
                            + byteSize
                            + ",\"fileOrder\":0}]"))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    JsonNode item = objectMapper.readTree(uploadResponse).get(0);
    URI uploadUrl = URI.create(item.get("uploadUrl").asString());
    String objectKey = item.get("objectKey").asString();

    HttpRequest put =
        HttpRequest.newBuilder(uploadUrl)
            .header("Content-Type", "image/png")
            .PUT(HttpRequest.BodyPublishers.ofByteArray(pngBytes(byteSize)))
            .build();
    HttpResponse<Void> putResponse = http.send(put, HttpResponse.BodyHandlers.discarding());
    assertThat(putResponse.statusCode()).isBetween(200, 299);

    mvc.perform(
            post("/api/v1/score-versions/" + versionId + "/score-files")
                .with(bearer(leader.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "[{\"objectKey\":\""
                        + objectKey
                        + "\",\"fileType\":\"IMAGE\",\"fileOrder\":0}]"))
        .andExpect(status().isCreated());
  }

  private List<Map<String, Object>> outboxRows(UUID jobId) {
    return jdbc.queryForList(
        "SELECT outbox_id, job_id, attempt, delay_seconds, created_at, published_at"
            + " FROM job_outbox WHERE job_id = ? ORDER BY created_at, outbox_id",
        jobId);
  }

  private static byte[] pngBytes(int length) {
    byte[] bytes = new byte[length];
    System.arraycopy(PNG_SIGNATURE, 0, bytes, 0, PNG_SIGNATURE.length);
    Arrays.fill(bytes, PNG_SIGNATURE.length, length, (byte) 0x2A);
    return bytes;
  }
}
