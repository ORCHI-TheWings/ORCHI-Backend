package com.thewings.orchi.infra.sqs;

import static com.thewings.orchi.support.AuthFixtures.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thewings.orchi.common.id.Ids;
import com.thewings.orchi.common.storage.ObjectStore;
import com.thewings.orchi.common.storage.StorageException;
import com.thewings.orchi.infra.s3.StorageProperties;
import com.thewings.orchi.jobs.JobService;
import com.thewings.orchi.jobs.JobStatus;
import com.thewings.orchi.jobs.JobType;
import com.thewings.orchi.jobs.ProcessingJob;
import com.thewings.orchi.jobs.spi.JobInputSource;
import com.thewings.orchi.jobs.transport.AiRoute;
import com.thewings.orchi.jobs.transport.JobInputException;
import com.thewings.orchi.jobs.transport.JobQueue;
import com.thewings.orchi.jobs.transport.JobRequestFactory;
import com.thewings.orchi.jobs.transport.OutboxRelay;
import com.thewings.orchi.jobs.transport.QueueException;
import com.thewings.orchi.jobs.transport.QueueMessage;
import com.thewings.orchi.jobs.transport.QueueRole;
import com.thewings.orchi.score.ScoreFile;
import com.thewings.orchi.score.ScoreFileRepository;
import com.thewings.orchi.support.AuthFixtures;
import com.thewings.orchi.support.AuthFixtures.Account;
import com.thewings.orchi.support.IntegrationTestBase;
import com.thewings.orchi.support.OrgFixtures;
import com.thewings.orchi.support.QueueTestSupport;
import com.thewings.orchi.support.ScoreFixtures;
import com.thewings.orchi.support.StorageFixtures;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.sqs.SqsClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * AT-78, AT-79, stale-row checks, permanent input-failure classification, and batch-stop behavior
 * for {@link OutboxRelay} against a real ElasticMQ container and MinIO object store.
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
  @Autowired ObjectStore objectStore;
  @Autowired S3Client s3Client;
  @Autowired StorageProperties storageProperties;
  @Autowired Clock clock;

  private AuthFixtures auth;
  private OrgFixtures org;
  private ScoreFixtures scores;
  private StorageFixtures storage;
  private SqsClient sqsClient;
  private JobQueue jobQueue;

  @BeforeEach
  void setUp() {
    auth = new AuthFixtures(mvc, objectMapper);
    org = new OrgFixtures(mvc, objectMapper);
    scores = new ScoreFixtures(mvc, objectMapper);
    storage = new StorageFixtures(s3Client, storageProperties);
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
    scores.createScorePart(leader, score1, "Part 1");
    UUID score2 = scores.createScore(leader, groupId, "Score2");
    scores.createScorePart(leader, score2, "Part 1");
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
    assertThat(source.get("bucket").asString()).isEqualTo("orchi");
    assertThat(source.get("key").asString()).isEqualTo(v1File.getFileUri());
    assertThat(source.get("contentType").asString()).isEqualTo("image/png");
    assertThat(source.get("byteSize").longValue()).isEqualTo(1000L);

    JsonNode output = payload.get("output");
    assertThat(output.get("bucket").asString()).isEqualTo("orchi");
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
    scores.createScorePart(leader, scoreId, "Part 1");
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
    UUID v2 = createDraft(leader, score2);
    registerPng(leader, v2, 1000);
    ProcessingJob advancedJob = jobService.latest(JobType.RECOGNITION, v2).orElseThrow();
    jdbc.update("UPDATE processing_job SET attempt = 1 WHERE job_id = ?", advancedJob.getId());

    OutboxRelay relay = relayFor(AiRoute.DIRECT, jobQueue);
    assertThat(relay.relayOnce()).isZero();

    assertThat(outboxRows(runningJob.getId()).get(0).get("published_at")).isNotNull();
    assertThat(outboxRows(advancedJob.getId()).get(0).get("published_at")).isNotNull();
    assertThat(jobQueue.receive(QueueRole.RECOGNITION, 10, Duration.ZERO)).isEmpty();
  }

  /**
   * Permanent input-construction failures fail each job with its spec §5.3 error code, mark its
   * outbox row handled, and never block a following valid job in the same batch.
   */
  @Test
  void inputConstructionFailuresMarkJobsFailedWithoutBlockingValidJob() throws Exception {
    Account leader = auth.newAccount("invalid-input-leader");
    UUID groupId = org.createOrchestra(leader, "BadInput-" + Ids.next());

    // 1) Missing object in MinIO -> FAILED source_not_found.
    UUID missingObjVersion = createDraft(leader, scores.createScore(leader, groupId, "MissingObj"));
    registerPng(leader, missingObjVersion, 1000);
    ScoreFile missingFile = scoreFiles.findByVersionIdOrderByFileOrderAsc(missingObjVersion).get(0);
    objectStore.delete(missingFile.getFileUri());
    final ProcessingJob missingObjJob =
        jobService.latest(JobType.RECOGNITION, missingObjVersion).orElseThrow();

    // 2) No ScoreFile row at all -> FAILED source_not_found.
    UUID noFileVersion = createDraft(leader, scores.createScore(leader, groupId, "NoFile"));
    final ProcessingJob noFileJob = jobService.submit(JobType.RECOGNITION, noFileVersion, null);

    // 3) Unsupported content type (PDF / non JPEG-PNG) -> FAILED invalid_source.
    UUID badTypeVersion = createDraft(leader, scores.createScore(leader, groupId, "BadType"));
    String pdfKey = "scores/bad-type/" + badTypeVersion + "/files/0.pdf";
    storage.put(pdfKey, "%PDF-1.7 sample".getBytes(StandardCharsets.UTF_8), "application/pdf");
    jdbc.update(
        "INSERT INTO score_file (file_id, version_id, file_uri, file_type, file_order)"
            + " VALUES (?, ?, ?, 'PDF', 0)",
        Ids.next(),
        badTypeVersion,
        pdfKey);
    final ProcessingJob badTypeJob = jobService.submit(JobType.RECOGNITION, badTypeVersion, null);

    // 4) Multiple ScoreFiles (sources length != 1) -> FAILED invalid_request.
    UUID multiFileVersion = createDraft(leader, scores.createScore(leader, groupId, "MultiFile"));
    registerPng(leader, multiFileVersion, 1000);
    String extraKey = "scores/multi/" + multiFileVersion + "/files/1.png";
    storage.put(extraKey, pngBytes(1000), "image/png");
    jdbc.update(
        "INSERT INTO score_file (file_id, version_id, file_uri, file_type, file_order)"
            + " VALUES (?, ?, ?, 'IMAGE', 1)",
        Ids.next(),
        multiFileVersion,
        extraKey);
    final ProcessingJob multiFileJob =
        jobService.latest(JobType.RECOGNITION, multiFileVersion).orElseThrow();

    // 5) Unsupported job type with no JobInputSource / queue -> FAILED invalid_request.
    UUID unsupportedVersion =
        createDraft(leader, scores.createScore(leader, groupId, "UnsupportedType"));
    ProcessingJob unsupportedJob =
        jobService.submit(JobType.ACCOMPANIMENT, unsupportedVersion, null);
    jdbc.update(
        "INSERT INTO job_outbox (outbox_id, job_id, attempt, delay_seconds, created_at)"
            + " VALUES (?, ?, 1, 0, ?)",
        Ids.next(),
        unsupportedJob.getId(),
        Timestamp.from(NOW));

    // 6) Valid job queued AFTER all five broken jobs -> must still be published in the same batch.
    UUID validScore = scores.createScore(leader, groupId, "ValidAfterBad");
    scores.createScorePart(leader, validScore, "Part 1");
    UUID validVersion = createDraft(leader, validScore);
    registerPng(leader, validVersion, 1000);
    ProcessingJob validJob = jobService.latest(JobType.RECOGNITION, validVersion).orElseThrow();

    // Force strict created_at ordering so broken jobs precede the valid job in the batch.
    List<UUID> orderedJobIds =
        List.of(
            missingObjJob.getId(),
            noFileJob.getId(),
            badTypeJob.getId(),
            multiFileJob.getId(),
            unsupportedJob.getId(),
            validJob.getId());
    for (int i = 0; i < orderedJobIds.size(); i++) {
      jdbc.update(
          "UPDATE job_outbox SET created_at = ? WHERE job_id = ?",
          Timestamp.from(NOW.plusSeconds(i)),
          orderedJobIds.get(i));
    }

    OutboxRelay relay = relayFor(AiRoute.DIRECT, jobQueue);
    assertThat(relay.relayOnce()).isEqualTo(1);

    assertFailedAndHandled(missingObjJob.getId(), JobInputException.SOURCE_NOT_FOUND);
    assertFailedAndHandled(noFileJob.getId(), JobInputException.SOURCE_NOT_FOUND);
    assertFailedAndHandled(badTypeJob.getId(), JobInputException.INVALID_SOURCE);
    assertFailedAndHandled(multiFileJob.getId(), JobInputException.INVALID_REQUEST);
    assertFailedAndHandled(unsupportedJob.getId(), JobInputException.INVALID_REQUEST);

    assertThat(jobService.get(validJob.getId()).getStatus()).isEqualTo(JobStatus.QUEUED);
    assertThat(outboxRows(validJob.getId()).get(0).get("published_at")).isNotNull();

    List<QueueMessage> messages = jobQueue.receive(QueueRole.RECOGNITION, 10, Duration.ZERO);
    assertThat(messages).hasSize(1);
    JsonNode body = objectMapper.readTree(messages.get(0).body());
    assertThat(body.get("jobId").asString()).isEqualTo(validJob.getId().toString());
    jobQueue.delete(QueueRole.RECOGNITION, messages.get(0).receiptHandle());
  }

  /**
   * A transient SQS send failure commits earlier rows in their own short transactions, leaves the
   * failing row and all subsequent rows unpublished, and stops the batch immediately.
   */
  @Test
  void sendFailureStopsBatchAndLeavesRemainingRowsUnpublished() throws Exception {
    Account leader = auth.newAccount("stop-batch-leader");
    UUID groupId = org.createOrchestra(leader, "StopBatch-" + Ids.next());

    UUID batch1Score = scores.createScore(leader, groupId, "Batch1");
    scores.createScorePart(leader, batch1Score, "Part 1");
    UUID v1 = createDraft(leader, batch1Score);
    UUID batch2Score = scores.createScore(leader, groupId, "Batch2");
    scores.createScorePart(leader, batch2Score, "Part 1");
    UUID v2 = createDraft(leader, batch2Score);
    UUID batch3Score = scores.createScore(leader, groupId, "Batch3");
    scores.createScorePart(leader, batch3Score, "Part 1");
    UUID v3 = createDraft(leader, batch3Score);
    registerPng(leader, v1, 1000);
    registerPng(leader, v2, 1000);
    registerPng(leader, v3, 1000);

    ProcessingJob j1 = jobService.latest(JobType.RECOGNITION, v1).orElseThrow();
    ProcessingJob j2 = jobService.latest(JobType.RECOGNITION, v2).orElseThrow();
    ProcessingJob j3 = jobService.latest(JobType.RECOGNITION, v3).orElseThrow();

    jdbc.update(
        "UPDATE job_outbox SET created_at = ? WHERE job_id = ?",
        Timestamp.from(NOW.plusSeconds(1)),
        j1.getId());
    jdbc.update(
        "UPDATE job_outbox SET created_at = ? WHERE job_id = ?",
        Timestamp.from(NOW.plusSeconds(2)),
        j2.getId());
    jdbc.update(
        "UPDATE job_outbox SET created_at = ? WHERE job_id = ?",
        Timestamp.from(NOW.plusSeconds(3)),
        j3.getId());

    List<String> attemptedJobIds = new ArrayList<>();
    JobQueue failOnSecond =
        new JobQueue() {
          @Override
          public void send(QueueRole queue, String body, int delaySeconds) {
            String jobId = objectMapper.readTree(body).get("jobId").asString();
            attemptedJobIds.add(jobId);
            if (j2.getId().toString().equals(jobId)) {
              throw new QueueException("simulated SQS outage", new RuntimeException("boom"));
            }
            jobQueue.send(queue, body, delaySeconds);
          }

          @Override
          public List<QueueMessage> receive(QueueRole queue, int max, Duration wait) {
            return jobQueue.receive(queue, max, wait);
          }

          @Override
          public void delete(QueueRole queue, String receiptHandle) {
            jobQueue.delete(queue, receiptHandle);
          }
        };

    OutboxRelay failingRelay = relayFor(AiRoute.DIRECT, failOnSecond);
    assertThat(failingRelay.relayOnce()).isEqualTo(1);

    // Batch stopped at J2: J3 was never even attempted.
    assertThat(attemptedJobIds).containsExactly(j1.getId().toString(), j2.getId().toString());
    assertThat(outboxRows(j1.getId()).get(0).get("published_at")).isNotNull();
    assertThat(outboxRows(j2.getId()).get(0).get("published_at")).isNull();
    assertThat(outboxRows(j3.getId()).get(0).get("published_at")).isNull();
    assertThat(jobService.get(j2.getId()).getStatus()).isEqualTo(JobStatus.QUEUED);
    assertThat(jobService.get(j3.getId()).getStatus()).isEqualTo(JobStatus.QUEUED);

    // Healthy relay resumes and publishes J2 and J3.
    OutboxRelay healthyRelay = relayFor(AiRoute.DIRECT, jobQueue);
    assertThat(healthyRelay.relayOnce()).isEqualTo(2);
    assertThat(outboxRows(j2.getId()).get(0).get("published_at")).isNotNull();
    assertThat(outboxRows(j3.getId()).get(0).get("published_at")).isNotNull();

    List<QueueMessage> all = jobQueue.receive(QueueRole.RECOGNITION, 10, Duration.ZERO);
    assertThat(all).hasSize(3);
    for (QueueMessage message : all) {
      jobQueue.delete(QueueRole.RECOGNITION, message.receiptHandle());
    }
  }

  /**
   * Repeated per-row preparation {@link StorageException}s never fail the job: the job stays {@code
   * QUEUED} at attempt 0 with an unpublished outbox row, backs off exponentially up to the cap
   * without blocking later valid jobs in the same or subsequent ticks, and publishes once storage
   * recovers.
   */
  @Test
  void preparationStorageExceptionSkipsRowBacksOffAndRecoversWithoutFailingJob() throws Exception {
    Account leader = auth.newAccount("prep-backoff-leader");
    UUID groupId = org.createOrchestra(leader, "PrepBackoff-" + Ids.next());

    UUID badScore = scores.createScore(leader, groupId, "BadStorage");
    scores.createScorePart(leader, badScore, "Part 1");
    UUID badVersion = createDraft(leader, badScore);
    UUID goodScore1 = scores.createScore(leader, groupId, "Good1");
    scores.createScorePart(leader, goodScore1, "Part 1");
    UUID goodVersion1 = createDraft(leader, goodScore1);
    UUID goodScore2 = scores.createScore(leader, groupId, "Good2");
    scores.createScorePart(leader, goodScore2, "Part 1");
    final UUID goodVersion2 = createDraft(leader, goodScore2);
    registerPng(leader, badVersion, 1000);
    registerPng(leader, goodVersion1, 1000);

    ProcessingJob badJob = jobService.latest(JobType.RECOGNITION, badVersion).orElseThrow();
    ProcessingJob goodJob1 = jobService.latest(JobType.RECOGNITION, goodVersion1).orElseThrow();

    // Ensure badJob is ordered BEFORE goodJob1 in job_outbox.
    jdbc.update(
        "UPDATE job_outbox SET created_at = ? WHERE job_id = ?",
        Timestamp.from(NOW.plusSeconds(1)),
        badJob.getId());
    jdbc.update(
        "UPDATE job_outbox SET created_at = ? WHERE job_id = ?",
        Timestamp.from(NOW.plusSeconds(2)),
        goodJob1.getId());

    JobInputSource realRecognitionSource =
        inputSources.stream()
            .filter(source -> source.type() == JobType.RECOGNITION)
            .findFirst()
            .orElseThrow();
    AtomicBoolean storageOutage = new AtomicBoolean(true);
    AtomicInteger badPrepAttempts = new AtomicInteger();
    JobInputSource flakySource =
        new JobInputSource() {
          @Override
          public JobType type() {
            return JobType.RECOGNITION;
          }

          @Override
          public Map<String, Object> input(UUID versionId) {
            if (badVersion.equals(versionId)) {
              badPrepAttempts.incrementAndGet();
              if (storageOutage.get()) {
                throw new StorageException("temporary storage outage", null);
              }
            }
            return realRecognitionSource.input(versionId);
          }
        };

    AtomicReference<Instant> fakeNow = new AtomicReference<>(NOW);
    Clock mutableClock =
        new Clock() {
          @Override
          public ZoneId getZone() {
            return ZoneOffset.UTC;
          }

          @Override
          public Clock withZone(ZoneId zone) {
            return this;
          }

          @Override
          public Instant instant() {
            return fakeNow.get();
          }
        };

    JobRequestFactory factory =
        new JobRequestFactory(List.of(flakySource), objectMapper, AiRoute.DIRECT, "orchi");
    OutboxRelay relay =
        new OutboxRelay(
            namedJdbc,
            transactionManager,
            factory,
            jobQueue,
            jobService,
            mutableClock,
            Duration.ofSeconds(2),
            Duration.ofSeconds(6));

    // Tick 1 (t=0): badJob fails prep (#1, backoff 2s) and does NOT block goodJob1 in same tick.
    assertThat(relay.relayOnce()).isEqualTo(1);
    assertThat(badPrepAttempts.get()).isEqualTo(1);
    assertThat(jobService.get(badJob.getId()).getStatus()).isEqualTo(JobStatus.QUEUED);
    assertThat(jobService.get(badJob.getId()).getAttempt()).isZero();
    assertThat(outboxRows(badJob.getId()).get(0).get("published_at")).isNull();
    assertThat(outboxRows(goodJob1.getId()).get(0).get("published_at")).isNotNull();

    List<QueueMessage> tick1Messages = jobQueue.receive(QueueRole.RECOGNITION, 10, Duration.ZERO);
    assertThat(tick1Messages).hasSize(1);
    assertThat(objectMapper.readTree(tick1Messages.get(0).body()).get("jobId").asString())
        .isEqualTo(goodJob1.getId().toString());
    jobQueue.delete(QueueRole.RECOGNITION, tick1Messages.get(0).receiptHandle());

    // Tick 2 (t=+1s, inside 2s backoff): badJob excluded from SQL claim; goodJob2 still publishes.
    registerPng(leader, goodVersion2, 1000);
    final ProcessingJob goodJob2 =
        jobService.latest(JobType.RECOGNITION, goodVersion2).orElseThrow();
    fakeNow.set(NOW.plusSeconds(1));

    assertThat(relay.relayOnce()).isEqualTo(1);
    assertThat(badPrepAttempts.get()).isEqualTo(1);
    assertThat(outboxRows(goodJob2.getId()).get(0).get("published_at")).isNotNull();
    List<QueueMessage> tick2Messages = jobQueue.receive(QueueRole.RECOGNITION, 10, Duration.ZERO);
    assertThat(tick2Messages).hasSize(1);
    assertThat(objectMapper.readTree(tick2Messages.get(0).body()).get("jobId").asString())
        .isEqualTo(goodJob2.getId().toString());
    jobQueue.delete(QueueRole.RECOGNITION, tick2Messages.get(0).receiptHandle());

    // Repeated failures (2s -> 4s -> 6s cap -> 6s cap) NEVER fail the job; row stays unpublished.
    fakeNow.set(NOW.plusSeconds(2));
    assertThat(relay.relayOnce()).isZero();
    assertThat(badPrepAttempts.get()).isEqualTo(2);

    // Still inside 4s backoff at t=+5s -> excluded.
    fakeNow.set(NOW.plusSeconds(5));
    assertThat(relay.relayOnce()).isZero();
    assertThat(badPrepAttempts.get()).isEqualTo(2);

    // Failure #3 at t=+6s -> capped at 6s backoff (until t=+12s).
    fakeNow.set(NOW.plusSeconds(6));
    assertThat(relay.relayOnce()).isZero();
    assertThat(badPrepAttempts.get()).isEqualTo(3);

    // Still inside 6s cap at t=+11s -> excluded.
    fakeNow.set(NOW.plusSeconds(11));
    assertThat(relay.relayOnce()).isZero();
    assertThat(badPrepAttempts.get()).isEqualTo(3);

    // Failures #4..#6 continue backing off at cap without failing the job.
    fakeNow.set(NOW.plusSeconds(12));
    assertThat(relay.relayOnce()).isZero();
    fakeNow.set(NOW.plusSeconds(18));
    assertThat(relay.relayOnce()).isZero();
    fakeNow.set(NOW.plusSeconds(24));
    assertThat(relay.relayOnce()).isZero();
    assertThat(badPrepAttempts.get()).isEqualTo(6);

    ProcessingJob stillQueued = jobService.get(badJob.getId());
    assertThat(stillQueued.getStatus()).isEqualTo(JobStatus.QUEUED);
    assertThat(stillQueued.getAttempt()).isZero();
    assertThat(stillQueued.getErrorCode()).isNull();
    assertThat(outboxRows(badJob.getId()).get(0).get("published_at")).isNull();

    // Storage recovers -> next due tick (t=+30s) publishes badJob cleanly.
    storageOutage.set(false);
    fakeNow.set(NOW.plusSeconds(30));
    assertThat(relay.relayOnce()).isEqualTo(1);
    assertThat(outboxRows(badJob.getId()).get(0).get("published_at")).isNotNull();

    List<QueueMessage> recovered = jobQueue.receive(QueueRole.RECOGNITION, 10, Duration.ZERO);
    assertThat(recovered).hasSize(1);
    assertThat(objectMapper.readTree(recovered.get(0).body()).get("jobId").asString())
        .isEqualTo(badJob.getId().toString());
    jobQueue.delete(QueueRole.RECOGNITION, recovered.get(0).receiptHandle());
  }

  /**
   * Hardening AT-10: a RECOGNITION JobRequest carries {@code payload.parts} ordered by {@code
   * ScorePart} ID ascending while preserving {@code payload.mode}, {@code sources} and {@code
   * output}.
   */
  @Test
  void requestCarriesPartSnapshot() throws Exception {
    Account leader = auth.newAccount("hardening-at10-leader");
    UUID groupId = org.createOrchestra(leader, "HardeningAT10-" + Ids.next());
    UUID scoreId = scores.createScore(leader, groupId, "PartSnapshotScore");
    UUID p1 = scores.createScorePart(leader, scoreId, "Flute");
    UUID p2 = scores.createScorePart(leader, scoreId, "Violin");
    assertThat(p1.compareTo(p2)).isLessThan(0);
    UUID versionId = createDraft(leader, scoreId);

    registerPng(leader, versionId, 1024);
    ScoreFile file = scoreFiles.findByVersionIdOrderByFileOrderAsc(versionId).get(0);
    ProcessingJob job = jobService.latest(JobType.RECOGNITION, versionId).orElseThrow();

    OutboxRelay relay = relayFor(AiRoute.DIRECT, jobQueue);
    assertThat(relay.relayOnce()).isEqualTo(1);

    List<QueueMessage> messages = jobQueue.receive(QueueRole.RECOGNITION, 10, Duration.ZERO);
    assertThat(messages).hasSize(1);
    assertThat(jobQueue.receive(QueueRole.RESTORATION, 10, Duration.ZERO)).isEmpty();

    JsonNode body = objectMapper.readTree(messages.get(0).body());
    assertThat(body.get("schemaVersion").intValue()).isEqualTo(2);
    assertThat(body.get("jobId").asString()).isEqualTo(job.getId().toString());
    assertThat(body.get("jobType").asString()).isEqualTo("RECOGNITION");
    assertThat(body.get("versionId").asString()).isEqualTo(versionId.toString());
    assertThat(body.get("attempt").intValue()).isEqualTo(1);

    JsonNode payload = body.get("payload");
    assertThat(payload.get("mode").asString()).isEqualTo("DIRECT");

    JsonNode sources = payload.get("sources");
    assertThat(sources.isArray()).isTrue();
    assertThat(sources).hasSize(1);
    JsonNode source = sources.get(0);
    assertThat(source.get("fileId").asString()).isEqualTo(file.getId().toString());
    assertThat(source.get("fileOrder").intValue()).isEqualTo(0);
    assertThat(source.get("bucket").asString()).isEqualTo("orchi");
    assertThat(source.get("key").asString()).isEqualTo(file.getFileUri());
    assertThat(source.get("contentType").asString()).isEqualTo("image/png");
    assertThat(source.get("byteSize").longValue()).isEqualTo(1024L);

    JsonNode output = payload.get("output");
    assertThat(output.get("bucket").asString()).isEqualTo("orchi");
    assertThat(output.get("prefix").asString())
        .isEqualTo("recognition/" + versionId + "/" + job.getId() + "/1/");

    JsonNode parts = payload.get("parts");
    assertThat(parts.isArray()).isTrue();
    assertThat(parts).hasSize(2);

    JsonNode part0 = parts.get(0);
    assertThat(part0.size()).isEqualTo(3);
    assertThat(part0.get("partIndex").intValue()).isEqualTo(0);
    assertThat(part0.get("scorePartId").asString()).isEqualTo(p1.toString());
    assertThat(part0.get("name").asString()).isEqualTo("Flute");

    JsonNode part1 = parts.get(1);
    assertThat(part1.size()).isEqualTo(3);
    assertThat(part1.get("partIndex").intValue()).isEqualTo(1);
    assertThat(part1.get("scorePartId").asString()).isEqualTo(p2.toString());
    assertThat(part1.get("name").asString()).isEqualTo("Violin");

    jobQueue.delete(QueueRole.RECOGNITION, messages.get(0).receiptHandle());
  }

  /**
   * F4 / AI spec §5.1: a score with zero {@code ScorePart} rows fails its recognition job
   * permanently with {@code invalid_request} instead of publishing an empty {@code payload.parts}.
   */
  @Test
  void recognitionWithoutPartsFailsWithoutPublishing() throws Exception {
    Account leader = auth.newAccount("f4-no-parts-leader");
    UUID groupId = org.createOrchestra(leader, "F4NoParts-" + Ids.next());
    UUID scoreId = scores.createScore(leader, groupId, "NoPartsScore");
    UUID versionId = createDraft(leader, scoreId);

    registerPng(leader, versionId, 1024);
    ProcessingJob job = jobService.latest(JobType.RECOGNITION, versionId).orElseThrow();

    OutboxRelay relay = relayFor(AiRoute.DIRECT, jobQueue);
    assertThat(relay.relayOnce()).isZero();

    assertFailedAndHandled(job.getId(), JobInputException.INVALID_REQUEST);
    assertThat(jobQueue.receive(QueueRole.RECOGNITION, 10, Duration.ZERO)).isEmpty();
    assertThat(jobQueue.receive(QueueRole.RESTORATION, 10, Duration.ZERO)).isEmpty();
  }

  private void assertFailedAndHandled(UUID jobId, String expectedErrorCode) {
    ProcessingJob job = jobService.get(jobId);
    assertThat(job.getStatus()).isEqualTo(JobStatus.FAILED);
    assertThat(job.getErrorCode()).isEqualTo(expectedErrorCode);
    assertThat(outboxRows(jobId)).hasSize(1);
    assertThat(outboxRows(jobId).get(0).get("published_at")).isNotNull();
  }

  private OutboxRelay relayFor(AiRoute route, JobQueue queue) {
    JobRequestFactory factory = new JobRequestFactory(inputSources, objectMapper, route, "orchi");
    return new OutboxRelay(namedJdbc, transactionManager, factory, queue, jobService, clock);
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
