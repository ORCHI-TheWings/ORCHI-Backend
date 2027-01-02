package com.thewings.orci.score.version;

import static com.thewings.orci.support.AuthFixtures.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thewings.orci.common.id.Ids;
import com.thewings.orci.common.storage.ObjectStore;
import com.thewings.orci.infra.s3.StorageProperties;
import com.thewings.orci.jobs.EventResult;
import com.thewings.orci.jobs.JobEvent;
import com.thewings.orci.jobs.JobEventType;
import com.thewings.orci.jobs.JobService;
import com.thewings.orci.jobs.JobStatus;
import com.thewings.orci.jobs.JobType;
import com.thewings.orci.jobs.JobsProperties;
import com.thewings.orci.jobs.ProcessingJob;
import com.thewings.orci.notation.MeasureRepository;
import com.thewings.orci.notation.MusicElementRepository;
import com.thewings.orci.score.ScoreVersionRepository;
import com.thewings.orci.score.ScoreVersionTestHelper;
import com.thewings.orci.score.VersionStatus;
import com.thewings.orci.support.AuthFixtures;
import com.thewings.orci.support.AuthFixtures.Account;
import com.thewings.orci.support.IntegrationTestBase;
import com.thewings.orci.support.NotationJsonFixtures;
import com.thewings.orci.support.NotationJsonFixtures.Artifact;
import com.thewings.orci.support.OrgFixtures;
import com.thewings.orci.support.ScoreFixtures;
import com.thewings.orci.support.StorageFixtures;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import software.amazon.awssdk.services.s3.S3Client;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** AT-02 and AT-03: discarding a draft or deleting a group cancels active jobs on its versions. */
class DiscardCancelsJobsIT extends IntegrationTestBase {

  private static final String WORKER_VERSION = "orci-ai-worker/0.2.0 recognition/0.1.0";
  private static final byte[] PNG_SIGNATURE =
      new byte[] {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper objectMapper;
  @Autowired ScoreVersionRepository scoreVersions;
  @Autowired JobService jobService;
  @Autowired JobsProperties jobsProperties;
  @Autowired MeasureRepository measures;
  @Autowired MusicElementRepository elements;
  @Autowired ObjectStore objectStore;
  @Autowired S3Client s3Client;
  @Autowired StorageProperties storageProperties;
  @Autowired JdbcTemplate jdbc;

  private AuthFixtures auth;
  private OrgFixtures org;
  private ScoreFixtures scores;
  private ScoreVersionTestHelper versions;
  private StorageFixtures storage;
  private final HttpClient http = HttpClient.newHttpClient();

  @BeforeEach
  void setUp() {
    auth = new AuthFixtures(mvc, objectMapper);
    org = new OrgFixtures(mvc, objectMapper);
    scores = new ScoreFixtures(mvc, objectMapper);
    versions = new ScoreVersionTestHelper(mvc, objectMapper);
    storage = new StorageFixtures(s3Client, storageProperties);
  }

  /**
   * AT-02: discarding a draft fails its running recognition job with {@code version_discarded},
   * deletes attempt artifacts after commit, ignores late worker completion, and prevents watchdog
   * redispatch.
   */
  @Test
  void discardFailsActiveRecognitionJob() throws Exception {
    Account leader = auth.newAccount("at02-leader");
    UUID groupId = org.createOrchestra(leader, "AT-02-G-" + Ids.next());
    UUID scoreId = scores.createScore(leader, groupId, "AT-02-Score");
    final UUID partId = scores.createScorePart(leader, scoreId, "Part 1");
    UUID versionId = versions.createFirstDraft(leader, scoreId);
    UUID fileId = uploadAndRegisterPng(leader, versionId);

    ProcessingJob queued = jobService.latest(JobType.RECOGNITION, versionId).orElseThrow();
    UUID jobId = queued.getId();
    Instant startedAt = NOW.plusSeconds(2);
    assertThat(
            jobService.onEvent(
                new JobEvent(
                    jobId,
                    JobType.RECOGNITION,
                    versionId,
                    1,
                    JobEventType.STARTED,
                    WORKER_VERSION,
                    startedAt,
                    startedAt,
                    null,
                    null)))
        .isEqualTo(EventResult.APPLIED);
    assertThat(jobService.get(jobId).getStatus()).isEqualTo(JobStatus.RUNNING);
    assertThat(jobService.get(jobId).getAttempt()).isEqualTo(1);

    String attemptPrefix = NotationJsonFixtures.attemptPrefix(versionId, jobId, 1);
    Artifact notation = NotationJsonFixtures.build(jobId, versionId, fileId, List.of(partId));
    NotationJsonFixtures.putAttemptOutputs(storage, attemptPrefix, notation);
    String jobRootPrefix = "recognition/" + versionId + "/" + jobId + "/";
    assertThat(objectStore.listKeys(jobRootPrefix)).hasSize(3);

    final List<Map<String, Object>> outboxBefore = outboxRows(jobId);

    // 1. Discard draft V -> 200, V DISCARDED, J FAILED (version_discarded), S3 prefix cleaned up.
    mvc.perform(
            post("/api/v1/score-versions/" + versionId + "/discard")
                .with(bearer(leader.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.versionId").value(versionId.toString()))
        .andExpect(jsonPath("$.versionStatus").value("DISCARDED"));

    assertThat(scoreVersions.findById(versionId).orElseThrow().getVersionStatus())
        .isEqualTo(VersionStatus.DISCARDED);
    ProcessingJob afterDiscard = jobService.get(jobId);
    assertThat(afterDiscard.getStatus()).isEqualTo(JobStatus.FAILED);
    assertThat(afterDiscard.getErrorCode()).isEqualTo(JobService.VERSION_DISCARDED);
    assertThat(afterDiscard.getFinishedAt()).isEqualTo(NOW);
    assertThat(afterDiscard.getResultRef()).isNull();
    awaitEmptyPrefix(jobRootPrefix);

    // 2. Late SUCCEEDED event for J (attempt 1, same resultRef) -> IGNORED, 0 measures, J intact.
    Map<String, Object> lateOutput =
        notation.toEventResult(storageProperties.bucket(), attemptPrefix);
    EventResult lateResult =
        jobService.onEvent(
            new JobEvent(
                jobId,
                JobType.RECOGNITION,
                versionId,
                1,
                JobEventType.SUCCEEDED,
                WORKER_VERSION,
                startedAt,
                startedAt.plusSeconds(30),
                lateOutput,
                null));
    assertThat(lateResult).isEqualTo(EventResult.IGNORED);
    assertThat(measures.countByVersionId(versionId)).isZero();
    assertThat(elements.findByVersionId(versionId)).isEmpty();

    ProcessingJob afterLateEvent = jobService.get(jobId);
    assertThat(afterLateEvent.getStatus()).isEqualTo(JobStatus.FAILED);
    assertThat(afterLateEvent.getErrorCode()).isEqualTo(JobService.VERSION_DISCARDED);
    assertThat(afterLateEvent.getAttempt()).isEqualTo(1);
    assertThat(afterLateEvent.getResultRef()).isNull();
    assertThat(afterLateEvent.getFinishedAt()).isEqualTo(NOW);

    // 3. Watchdog sweep does not create any new outbox row for J.
    Instant sweepNow =
        NOW.plus(jobsProperties.recognitionTimeout())
            .plus(jobsProperties.dispatchWaitLimit())
            .plusSeconds(60);
    jobService.sweep(sweepNow);
    assertThat(outboxRows(jobId)).isEqualTo(outboxBefore);
    assertThat(jobService.get(jobId).getStatus()).isEqualTo(JobStatus.FAILED);
    assertThat(jobService.get(jobId).getErrorCode()).isEqualTo(JobService.VERSION_DISCARDED);
  }

  /**
   * AT-03: deleting group G cancels active jobs on all of G's versions (VA and draft VD) with
   * {@code version_discarded} while leaving active jobs in another group H untouched.
   */
  @Test
  void groupDiscardFailsActiveJobs() throws Exception {
    Account leader = auth.newAccount("at03-leader");
    UUID groupG = org.createOrchestra(leader, "AT-03-G-" + Ids.next());
    UUID scoreG = scores.createScore(leader, groupG, "AT-03-Score-G");
    scores.createScorePart(leader, scoreG, "Part 1");
    UUID va = versions.createAndPublishFirst(leader, scoreG);

    String pdfJobBody =
        mvc.perform(
                post("/api/v1/score-versions/" + va + "/processing-jobs")
                    .with(bearer(leader.accessToken()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"jobType\":\"PDF_EXPORT\"}"))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.jobType").value("PDF_EXPORT"))
            .andExpect(jsonPath("$.status").value("QUEUED"))
            .andReturn()
            .getResponse()
            .getContentAsString(StandardCharsets.UTF_8);
    final UUID vaPdfJobId =
        UUID.fromString(objectMapper.readTree(pdfJobBody).get("jobId").asString());

    UUID vd =
        versions.createFirstDraft(leader, scores.createScore(leader, groupG, "AT-03-Score-GD"));
    UUID vdRecognitionJobId = jobService.submit(JobType.RECOGNITION, vd, leader.userId()).getId();
    assertThat(jobService.get(vdRecognitionJobId).getStatus()).isEqualTo(JobStatus.QUEUED);

    UUID groupH = org.createOrchestra(leader, "AT-03-H-" + Ids.next());
    UUID scoreH = scores.createScore(leader, groupH, "AT-03-Score-H");
    scores.createScorePart(leader, scoreH, "Part 1");
    UUID vh = versions.createFirstDraft(leader, scoreH);
    uploadAndRegisterPng(leader, vh);
    UUID vhRecognitionJobId = jobService.latest(JobType.RECOGNITION, vh).orElseThrow().getId();
    assertThat(jobService.get(vhRecognitionJobId).getStatus()).isEqualTo(JobStatus.QUEUED);

    // Delete group G via the public group deletion API.
    mvc.perform(
            post("/api/v1/part-groups/" + groupG + "/delete-group")
                .with(bearer(leader.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.groupId").value(groupG.toString()))
        .andExpect(jsonPath("$.groupStatus").value("DISCARDED"));

    assertThat(scoreVersions.findById(va).orElseThrow().getVersionStatus())
        .isEqualTo(VersionStatus.DISCARDED);
    assertThat(scoreVersions.findById(vd).orElseThrow().getVersionStatus())
        .isEqualTo(VersionStatus.DISCARDED);
    assertThat(scoreVersions.findById(vh).orElseThrow().getVersionStatus())
        .isEqualTo(VersionStatus.DRAFT);

    ProcessingJob vaPdfJobAfter = jobService.get(vaPdfJobId);
    assertThat(vaPdfJobAfter.getStatus()).isEqualTo(JobStatus.FAILED);
    assertThat(vaPdfJobAfter.getErrorCode()).isEqualTo(JobService.VERSION_DISCARDED);
    assertThat(vaPdfJobAfter.getFinishedAt()).isEqualTo(NOW);

    List<ProcessingJob> allVaJobs = jobService.list(va, PageRequest.of(0, 10)).getContent();
    assertThat(allVaJobs).isNotEmpty();
    assertThat(allVaJobs).extracting(ProcessingJob::getStatus).containsOnly(JobStatus.FAILED);
    assertThat(allVaJobs)
        .extracting(ProcessingJob::getErrorCode)
        .containsOnly(JobService.VERSION_DISCARDED);

    ProcessingJob vdRecognitionAfter = jobService.get(vdRecognitionJobId);
    assertThat(vdRecognitionAfter.getStatus()).isEqualTo(JobStatus.FAILED);
    assertThat(vdRecognitionAfter.getErrorCode()).isEqualTo(JobService.VERSION_DISCARDED);
    assertThat(vdRecognitionAfter.getFinishedAt()).isEqualTo(NOW);

    ProcessingJob vhRecognitionAfter = jobService.get(vhRecognitionJobId);
    assertThat(vhRecognitionAfter.getStatus()).isEqualTo(JobStatus.QUEUED);
    assertThat(vhRecognitionAfter.getErrorCode()).isNull();
    assertThat(vhRecognitionAfter.getFinishedAt()).isNull();
  }

  /**
   * F1: concurrent draft discard and worker {@code SUCCEEDED} event serialize cleanly on the job
   * lock without deadlocking and always end in a consistent job/notation state.
   */
  @Test
  void discardAndResultEventRaceSerializes() throws Exception {
    Account leader = auth.newAccount("f1-race-leader");
    UUID groupId = org.createOrchestra(leader, "F1-Race-G-" + Ids.next());

    for (int iteration = 0; iteration < 5; iteration++) {
      runDiscardVsSucceededEventRace(leader, groupId, iteration);
    }
  }

  /**
   * Hardening AT-08 / C-C1: saving edits on V1 while it is still recognizing fails with 409
   * VERSION_NOT_READY and leaves V1 and its active jobs intact.
   */
  @Test
  void saveBlockedWhileRecognizingLeavesJobsIntact() throws Exception {
    Account leader = auth.newAccount("f2-blocked-leader");
    UUID groupId = org.createOrchestra(leader, "F2-Blocked-G-" + Ids.next());
    UUID scoreId = scores.createScore(leader, groupId, "F2-Blocked-Score");
    scores.createScorePart(leader, scoreId, "Part 1");
    UUID v1 = versions.createAndPublishFirst(leader, scoreId);

    UUID v1AccompanimentJobId = jobService.latest(JobType.ACCOMPANIMENT, v1).orElseThrow().getId();
    assertThat(jobService.get(v1AccompanimentJobId).getStatus()).isEqualTo(JobStatus.QUEUED);

    UUID v1RecognitionJobId = jobService.submit(JobType.RECOGNITION, v1, leader.userId()).getId();
    assertThat(jobService.get(v1RecognitionJobId).getStatus()).isEqualTo(JobStatus.QUEUED);

    String pdfJobBody =
        mvc.perform(
                post("/api/v1/score-versions/" + v1 + "/processing-jobs")
                    .with(bearer(leader.accessToken()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"jobType\":\"PDF_EXPORT\"}"))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.jobType").value("PDF_EXPORT"))
            .andExpect(jsonPath("$.status").value("QUEUED"))
            .andReturn()
            .getResponse()
            .getContentAsString(StandardCharsets.UTF_8);
    UUID v1PdfJobId = UUID.fromString(objectMapper.readTree(pdfJobBody).get("jobId").asString());

    mvc.perform(
            post("/api/v1/score-versions/" + v1 + "/save-edits")
                .with(bearer(leader.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(ScoreVersionTestHelper.sharedMemoEdit())))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("VERSION_NOT_READY"))
        .andExpect(jsonPath("$.type").value("https://orchi.fun/problems/version-not-ready"));

    assertThat(scoreVersions.findById(v1).orElseThrow().getVersionStatus())
        .isEqualTo(VersionStatus.ACTIVE);
    assertThat(scoreVersions.findByScoreIdIn(List.of(scoreId))).hasSize(1);

    ProcessingJob recognitionAfter = jobService.get(v1RecognitionJobId);
    assertThat(recognitionAfter.getStatus()).isEqualTo(JobStatus.QUEUED);
    assertThat(recognitionAfter.getErrorCode()).isNull();
    assertThat(recognitionAfter.getFinishedAt()).isNull();

    ProcessingJob pdfAfter = jobService.get(v1PdfJobId);
    assertThat(pdfAfter.getStatus()).isEqualTo(JobStatus.QUEUED);
    assertThat(pdfAfter.getErrorCode()).isNull();
    assertThat(pdfAfter.getFinishedAt()).isNull();

    ProcessingJob accompanimentAfter = jobService.get(v1AccompanimentJobId);
    assertThat(accompanimentAfter.getStatus()).isEqualTo(JobStatus.QUEUED);
    assertThat(accompanimentAfter.getErrorCode()).isNull();
    assertThat(accompanimentAfter.getFinishedAt()).isNull();

    assertThat(jobService.list(v1, PageRequest.of(0, 10)).getContent()).hasSize(3);
  }

  /**
   * F2 / C-L1: {@link JobService#cancelActive(UUID, String, Set)} filtered to {@code RECOGNITION}
   * fails only the active recognition job with {@code version_superseded}, leaves {@code
   * PDF_EXPORT} and {@code ACCOMPANIMENT} jobs untouched, and causes a late {@code SUCCEEDED} event
   * for the recognition job to be ignored with no measures persisted.
   */
  @Test
  void cancelActiveWithTypeFilterFailsOnlyRecognition() throws Exception {
    Account leader = auth.newAccount("f2-supersede-leader");
    UUID groupId = org.createOrchestra(leader, "F2-Supersede-G-" + Ids.next());
    UUID scoreId = scores.createScore(leader, groupId, "F2-Supersede-Score");
    final UUID partId = scores.createScorePart(leader, scoreId, "Part 1");
    UUID v1 = versions.createAndPublishFirst(leader, scoreId);

    UUID v1AccompanimentJobId = jobService.latest(JobType.ACCOMPANIMENT, v1).orElseThrow().getId();
    assertThat(jobService.get(v1AccompanimentJobId).getStatus()).isEqualTo(JobStatus.QUEUED);

    UUID v1RecognitionJobId = jobService.submit(JobType.RECOGNITION, v1, leader.userId()).getId();
    assertThat(jobService.get(v1RecognitionJobId).getStatus()).isEqualTo(JobStatus.QUEUED);

    String pdfJobBody =
        mvc.perform(
                post("/api/v1/score-versions/" + v1 + "/processing-jobs")
                    .with(bearer(leader.accessToken()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"jobType\":\"PDF_EXPORT\"}"))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.jobType").value("PDF_EXPORT"))
            .andExpect(jsonPath("$.status").value("QUEUED"))
            .andReturn()
            .getResponse()
            .getContentAsString(StandardCharsets.UTF_8);
    final UUID v1PdfJobId =
        UUID.fromString(objectMapper.readTree(pdfJobBody).get("jobId").asString());

    String attemptPrefix = NotationJsonFixtures.attemptPrefix(v1, v1RecognitionJobId, 1);
    Artifact notation =
        NotationJsonFixtures.build(v1RecognitionJobId, v1, Ids.next(), List.of(partId));
    NotationJsonFixtures.putAttemptOutputs(storage, attemptPrefix, notation);

    int cancelled =
        jobService.cancelActive(v1, JobService.VERSION_SUPERSEDED, Set.of(JobType.RECOGNITION));
    assertThat(cancelled).isEqualTo(1);

    ProcessingJob recognitionAfter = jobService.get(v1RecognitionJobId);
    assertThat(recognitionAfter.getStatus()).isEqualTo(JobStatus.FAILED);
    assertThat(recognitionAfter.getErrorCode()).isEqualTo(JobService.VERSION_SUPERSEDED);
    assertThat(recognitionAfter.getFinishedAt()).isEqualTo(NOW);
    assertThat(recognitionAfter.getResultRef()).isNull();

    ProcessingJob pdfAfter = jobService.get(v1PdfJobId);
    assertThat(pdfAfter.getStatus()).isEqualTo(JobStatus.QUEUED);
    assertThat(pdfAfter.getErrorCode()).isNull();
    assertThat(pdfAfter.getFinishedAt()).isNull();

    ProcessingJob accompanimentAfter = jobService.get(v1AccompanimentJobId);
    assertThat(accompanimentAfter.getStatus()).isEqualTo(JobStatus.QUEUED);
    assertThat(accompanimentAfter.getErrorCode()).isNull();
    assertThat(accompanimentAfter.getFinishedAt()).isNull();

    Instant startedAt = NOW.plusSeconds(2);
    EventResult lateResult =
        jobService.onEvent(
            new JobEvent(
                v1RecognitionJobId,
                JobType.RECOGNITION,
                v1,
                1,
                JobEventType.SUCCEEDED,
                WORKER_VERSION,
                startedAt,
                startedAt.plusSeconds(30),
                notation.toEventResult(storageProperties.bucket(), attemptPrefix),
                null));
    assertThat(lateResult).isEqualTo(EventResult.IGNORED);
    assertThat(measures.countByVersionId(v1)).isZero();
    assertThat(elements.findByVersionId(v1)).isEmpty();
    assertThat(jobService.get(v1RecognitionJobId).getStatus()).isEqualTo(JobStatus.FAILED);
    assertThat(jobService.get(v1RecognitionJobId).getErrorCode())
        .isEqualTo(JobService.VERSION_SUPERSEDED);
  }

  private void runDiscardVsSucceededEventRace(Account leader, UUID groupId, int iteration)
      throws Exception {
    UUID scoreId = scores.createScore(leader, groupId, "F1-Race-Score-" + iteration);
    final UUID partId = scores.createScorePart(leader, scoreId, "Part 1");
    UUID versionId = versions.createFirstDraft(leader, scoreId);
    UUID fileId = uploadAndRegisterPng(leader, versionId);

    UUID jobId = jobService.latest(JobType.RECOGNITION, versionId).orElseThrow().getId();
    Instant startedAt = NOW.plusSeconds(2);
    assertThat(
            jobService.onEvent(
                new JobEvent(
                    jobId,
                    JobType.RECOGNITION,
                    versionId,
                    1,
                    JobEventType.STARTED,
                    WORKER_VERSION,
                    startedAt,
                    startedAt,
                    null,
                    null)))
        .isEqualTo(EventResult.APPLIED);

    String attemptPrefix = NotationJsonFixtures.attemptPrefix(versionId, jobId, 1);
    Artifact notation = NotationJsonFixtures.build(jobId, versionId, fileId, List.of(partId));
    NotationJsonFixtures.putAttemptOutputs(storage, attemptPrefix, notation);

    JobEvent succeededEvent =
        new JobEvent(
            jobId,
            JobType.RECOGNITION,
            versionId,
            1,
            JobEventType.SUCCEEDED,
            WORKER_VERSION,
            startedAt,
            startedAt.plusSeconds(30),
            notation.toEventResult(storageProperties.bucket(), attemptPrefix),
            null);

    CountDownLatch ready = new CountDownLatch(2);
    CountDownLatch start = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(2);
    MockHttpServletResponse discardResponse;
    EventResult eventResult;
    try {
      Future<MockHttpServletResponse> discardFuture =
          pool.submit(
              () -> {
                ready.countDown();
                assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                return mvc.perform(
                        post("/api/v1/score-versions/" + versionId + "/discard")
                            .with(bearer(leader.accessToken())))
                    .andReturn()
                    .getResponse();
              });
      final Future<EventResult> eventFuture =
          pool.submit(
              () -> {
                ready.countDown();
                assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                return jobService.onEvent(succeededEvent);
              });

      assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
      start.countDown();

      discardResponse = discardFuture.get(15, TimeUnit.SECONDS);
      eventResult = eventFuture.get(15, TimeUnit.SECONDS);
    } finally {
      pool.shutdownNow();
    }

    assertThat(discardResponse.getStatus()).isEqualTo(200);
    assertThat(scoreVersions.findById(versionId).orElseThrow().getVersionStatus())
        .isEqualTo(VersionStatus.DISCARDED);

    ProcessingJob finalJob = jobService.get(jobId);
    long measureCount = measures.countByVersionId(versionId);
    int elementCount = elements.findByVersionId(versionId).size();

    if (finalJob.getStatus() == JobStatus.FAILED) {
      assertThat(finalJob.getErrorCode()).isEqualTo(JobService.VERSION_DISCARDED);
      assertThat(eventResult).isEqualTo(EventResult.IGNORED);
      assertThat(measureCount).isZero();
      assertThat(elementCount).isZero();
      awaitEmptyPrefix("recognition/" + versionId + "/" + jobId + "/");
    } else {
      assertThat(finalJob.getStatus()).isEqualTo(JobStatus.SUCCEEDED);
      assertThat(eventResult).isEqualTo(EventResult.APPLIED);
      assertThat(measureCount).isEqualTo(3L);
      assertThat(elementCount).isEqualTo(5);
    }
  }

  private void awaitEmptyPrefix(String prefix) throws InterruptedException {
    long deadlineNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
    while (!objectStore.listKeys(prefix).isEmpty() && System.nanoTime() < deadlineNanos) {
      Thread.sleep(25);
    }
    assertThat(objectStore.listKeys(prefix)).isEmpty();
  }

  private UUID uploadAndRegisterPng(Account author, UUID versionId) throws Exception {
    byte[] payload = pngBytes(256);
    String uploadUrlBody =
        mvc.perform(
                post("/api/v1/score-versions/" + versionId + "/score-files/upload-urls")
                    .with(bearer(author.accessToken()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        "[{\"fileType\":\"IMAGE\",\"contentType\":\"image/png\","
                            + "\"byteSize\":"
                            + payload.length
                            + ",\"fileOrder\":0}]"))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString(StandardCharsets.UTF_8);
    JsonNode issued = objectMapper.readTree(uploadUrlBody).get(0);
    URI uploadUrl = URI.create(issued.get("uploadUrl").asString());
    String objectKey = issued.get("objectKey").asString();

    HttpResponse<Void> putResponse =
        http.send(
            HttpRequest.newBuilder(uploadUrl)
                .header("Content-Type", "image/png")
                .PUT(HttpRequest.BodyPublishers.ofByteArray(payload))
                .build(),
            HttpResponse.BodyHandlers.discarding());
    assertThat(putResponse.statusCode()).isEqualTo(200);

    String registeredBody =
        mvc.perform(
                post("/api/v1/score-versions/" + versionId + "/score-files")
                    .with(bearer(author.accessToken()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        "[{\"objectKey\":\""
                            + objectKey
                            + "\",\"fileType\":\"IMAGE\",\"fileOrder\":0}]"))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getContentAsString(StandardCharsets.UTF_8);
    JsonNode registered = objectMapper.readTree(registeredBody).get(0);
    return UUID.fromString(registered.get("fileId").asString());
  }

  private List<Map<String, Object>> outboxRows(UUID jobId) {
    return jdbc.queryForList(
        "SELECT outbox_id, job_id, attempt, delay_seconds, created_at, published_at"
            + " FROM job_outbox WHERE job_id = ?"
            + " ORDER BY created_at, outbox_id",
        jobId);
  }

  private static byte[] pngBytes(int length) {
    byte[] bytes = new byte[length];
    System.arraycopy(PNG_SIGNATURE, 0, bytes, 0, PNG_SIGNATURE.length);
    Arrays.fill(bytes, PNG_SIGNATURE.length, length, (byte) 0x2A);
    return bytes;
  }
}
