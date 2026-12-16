package com.thewings.orci.jobs;

import static org.assertj.core.api.Assertions.assertThat;

import com.thewings.orci.common.id.Ids;
import com.thewings.orci.support.AuthFixtures;
import com.thewings.orci.support.AuthFixtures.Account;
import com.thewings.orci.support.IntegrationTestBase;
import com.thewings.orci.support.OrgFixtures;
import com.thewings.orci.support.ScoreFixtures;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

/** AT-72, AT-73: worker event attempt rules, retry redispatch and result_invalid handling. */
@Import(JobEventHandlingIT.TestHandlerConfig.class)
class JobEventHandlingIT extends IntegrationTestBase {

  private static final String WORKER_VERSION =
      "orci-ai-worker/0.2.0 restoration/0.1.0 recognition/0.1.0";

  @Autowired JobService jobService;
  @Autowired ConfigurableRecognitionHandler handler;
  @Autowired JdbcTemplate jdbc;
  @Autowired MockMvc mvc;
  @Autowired ObjectMapper json;

  private AuthFixtures auth;
  private OrgFixtures org;
  private ScoreFixtures scores;

  @BeforeEach
  void setUp() {
    auth = new AuthFixtures(mvc, json);
    org = new OrgFixtures(mvc, json);
    scores = new ScoreFixtures(mvc, json);
    handler.reset();
  }

  /** AT-72: events are accepted or ignored according to state and attempt rules. */
  @Test
  void eventsFollowAttemptRules() {
    Account leader = auth.newAccount("at72-leader");
    UUID versionId = createDraftVersion(leader);
    ProcessingJob j1 = jobService.submit(JobType.RECOGNITION, versionId, null);
    final ProcessingJob j2 = jobService.submit(JobType.RECOGNITION, versionId, null);

    Instant s1 = NOW.plusSeconds(2);
    final Instant s2 = NOW.plusSeconds(10);

    // 1) J1: STARTED(attempt 2) -> IGNORED, still QUEUED attempt 0.
    assertThat(jobService.onEvent(startedEvent(j1.getId(), versionId, 2, s1, s1, WORKER_VERSION)))
        .isEqualTo(EventResult.IGNORED);
    ProcessingJob j1State = jobService.get(j1.getId());
    assertThat(j1State.getStatus()).isEqualTo(JobStatus.QUEUED);
    assertThat(j1State.getAttempt()).isZero();

    // 2) J1: STARTED(attempt 1, S1, W) -> APPLIED, RUNNING, attempt 1, startedAt S1, workerVersion
    // W.
    assertThat(jobService.onEvent(startedEvent(j1.getId(), versionId, 1, s1, s1, WORKER_VERSION)))
        .isEqualTo(EventResult.APPLIED);
    j1State = jobService.get(j1.getId());
    assertThat(j1State.getStatus()).isEqualTo(JobStatus.RUNNING);
    assertThat(j1State.getAttempt()).isEqualTo(1);
    assertThat(j1State.getStartedAt()).isEqualTo(s1);
    assertThat(j1State.getWorkerVersion()).isEqualTo(WORKER_VERSION);

    // 3) J1: duplicate STARTED(attempt 1) -> IGNORED.
    assertThat(
            jobService.onEvent(
                startedEvent(j1.getId(), versionId, 1, s1, s1.plusSeconds(1), WORKER_VERSION)))
        .isEqualTo(EventResult.IGNORED);

    // 4) J1: SUCCEEDED(attempt 1) -> APPLIED, SUCCEEDED, resultRef prefix, finishedAt, apply 1x.
    assertThat(
            jobService.onEvent(
                succeededEvent(j1.getId(), versionId, 1, s1, s1.plusSeconds(30), WORKER_VERSION)))
        .isEqualTo(EventResult.APPLIED);
    j1State = jobService.get(j1.getId());
    assertThat(j1State.getStatus()).isEqualTo(JobStatus.SUCCEEDED);
    assertThat(j1State.getResultRef())
        .isEqualTo("recognition/" + versionId + "/" + j1.getId() + "/1/");
    assertThat(j1State.getFinishedAt()).isEqualTo(NOW);
    assertThat(handler.appliedJobIds()).hasSize(1).containsExactly(j1.getId());

    // 5) J1: FAILED(attempt 1, retryable false) -> IGNORED, J1 unchanged.
    assertThat(
            jobService.onEvent(
                failedEvent(
                    j1.getId(),
                    versionId,
                    1,
                    s1,
                    s1.plusSeconds(35),
                    WORKER_VERSION,
                    "invalid_image",
                    false)))
        .isEqualTo(EventResult.IGNORED);
    j1State = jobService.get(j1.getId());
    assertThat(j1State.getStatus()).isEqualTo(JobStatus.SUCCEEDED);
    assertThat(j1State.getErrorCode()).isNull();

    // 6) J2: SUCCEEDED(attempt 1, S2) without STARTED -> APPLIED, SUCCEEDED, attempt 1, startedAt
    // S2.
    assertThat(
            jobService.onEvent(
                succeededEvent(j2.getId(), versionId, 1, s2, s2.plusSeconds(20), WORKER_VERSION)))
        .isEqualTo(EventResult.APPLIED);
    ProcessingJob j2State = jobService.get(j2.getId());
    assertThat(j2State.getStatus()).isEqualTo(JobStatus.SUCCEEDED);
    assertThat(j2State.getAttempt()).isEqualTo(1);
    assertThat(j2State.getStartedAt()).isEqualTo(s2);
    assertThat(j2State.getResultRef())
        .isEqualTo("recognition/" + versionId + "/" + j2.getId() + "/1/");
    assertThat(handler.appliedJobIds()).hasSize(2).containsExactly(j1.getId(), j2.getId());

    // 7) Unknown jobId -> UNKNOWN_JOB.
    assertThat(jobService.onEvent(startedEvent(Ids.next(), versionId, 1, s1, s1, WORKER_VERSION)))
        .isEqualTo(EventResult.UNKNOWN_JOB);
  }

  /**
   * AT-73: retryable failures redispatch with configured delays up to maxAttempts; non-retryable
   * and result_invalid fail immediately.
   */
  @Test
  void retryableFailuresRedispatchUntilMaxAttempts() {
    Account leader = auth.newAccount("at73-leader");
    UUID v1 = createDraftVersion(leader);
    UUID v2 = createDraftVersion(leader);
    UUID v3 = createDraftVersion(leader);

    ProcessingJob job = jobService.submit(JobType.RECOGNITION, v1, null);
    final ProcessingJob nonRetryableJob = jobService.submit(JobType.RECOGNITION, v2, null);
    final ProcessingJob invalidResultJob = jobService.submit(JobType.RECOGNITION, v3, null);
    handler.failVersionAsInvalid(v3);

    Instant t = NOW.plusSeconds(1);

    // 1) J: STARTED(1) -> FAILED(1, pipeline_error, retryable: true) => QUEUED, attempt 1, outbox
    // (2, 30s).
    assertThat(jobService.onEvent(startedEvent(job.getId(), v1, 1, t, t, WORKER_VERSION)))
        .isEqualTo(EventResult.APPLIED);
    assertThat(
            jobService.onEvent(
                failedEvent(
                    job.getId(),
                    v1,
                    1,
                    t,
                    t.plusSeconds(5),
                    WORKER_VERSION,
                    "pipeline_error",
                    true)))
        .isEqualTo(EventResult.APPLIED);
    ProcessingJob jobState = jobService.get(job.getId());
    assertThat(jobState.getStatus()).isEqualTo(JobStatus.QUEUED);
    assertThat(jobState.getAttempt()).isEqualTo(1);
    List<Map<String, Object>> jobOutbox = outboxRows(job.getId());
    assertThat(jobOutbox).hasSize(2);
    assertThat(jobOutbox.get(1).get("attempt")).isEqualTo(2);
    assertThat(jobOutbox.get(1).get("delay_seconds")).isEqualTo(30);

    // 2) J: STARTED(2) -> FAILED(2, out_of_memory, retryable: true) => QUEUED, attempt 2, outbox
    // (3, 120s).
    assertThat(
            jobService.onEvent(
                startedEvent(
                    job.getId(), v1, 2, t.plusSeconds(35), t.plusSeconds(35), WORKER_VERSION)))
        .isEqualTo(EventResult.APPLIED);
    assertThat(
            jobService.onEvent(
                failedEvent(
                    job.getId(),
                    v1,
                    2,
                    t.plusSeconds(35),
                    t.plusSeconds(40),
                    WORKER_VERSION,
                    "out_of_memory",
                    true)))
        .isEqualTo(EventResult.APPLIED);
    jobState = jobService.get(job.getId());
    assertThat(jobState.getStatus()).isEqualTo(JobStatus.QUEUED);
    assertThat(jobState.getAttempt()).isEqualTo(2);
    jobOutbox = outboxRows(job.getId());
    assertThat(jobOutbox).hasSize(3);
    assertThat(jobOutbox.get(2).get("attempt")).isEqualTo(3);
    assertThat(jobOutbox.get(2).get("delay_seconds")).isEqualTo(120);

    // 3) J: STARTED(3) -> FAILED(3, storage_error, retryable: true) => FAILED, errorCode
    // storage_error, finishedAt, still 3 outbox rows.
    assertThat(
            jobService.onEvent(
                startedEvent(
                    job.getId(), v1, 3, t.plusSeconds(170), t.plusSeconds(170), WORKER_VERSION)))
        .isEqualTo(EventResult.APPLIED);
    assertThat(
            jobService.onEvent(
                failedEvent(
                    job.getId(),
                    v1,
                    3,
                    t.plusSeconds(170),
                    t.plusSeconds(175),
                    WORKER_VERSION,
                    "storage_error",
                    true)))
        .isEqualTo(EventResult.APPLIED);
    jobState = jobService.get(job.getId());
    assertThat(jobState.getStatus()).isEqualTo(JobStatus.FAILED);
    assertThat(jobState.getAttempt()).isEqualTo(3);
    assertThat(jobState.getErrorCode()).isEqualTo("storage_error");
    assertThat(jobState.getFinishedAt()).isEqualTo(NOW);
    assertThat(outboxRows(job.getId())).hasSize(3);

    // 4) J': STARTED(1) -> FAILED(1, invalid_image, retryable: false) => FAILED, errorCode
    // invalid_image, 1 outbox row.
    assertThat(
            jobService.onEvent(startedEvent(nonRetryableJob.getId(), v2, 1, t, t, WORKER_VERSION)))
        .isEqualTo(EventResult.APPLIED);
    assertThat(
            jobService.onEvent(
                failedEvent(
                    nonRetryableJob.getId(),
                    v2,
                    1,
                    t,
                    t.plusSeconds(2),
                    WORKER_VERSION,
                    "invalid_image",
                    false)))
        .isEqualTo(EventResult.APPLIED);
    ProcessingJob nonRetryableState = jobService.get(nonRetryableJob.getId());
    assertThat(nonRetryableState.getStatus()).isEqualTo(JobStatus.FAILED);
    assertThat(nonRetryableState.getErrorCode()).isEqualTo("invalid_image");
    assertThat(outboxRows(nonRetryableJob.getId())).hasSize(1);

    // 5) J'': SUCCEEDED(1) -> handler throws ResultInvalidException => FAILED, errorCode
    // result_invalid, attempt 1, 1 outbox row.
    assertThat(
            jobService.onEvent(
                succeededEvent(
                    invalidResultJob.getId(), v3, 1, t, t.plusSeconds(10), WORKER_VERSION)))
        .isEqualTo(EventResult.APPLIED);
    ProcessingJob invalidResultState = jobService.get(invalidResultJob.getId());
    assertThat(invalidResultState.getStatus()).isEqualTo(JobStatus.FAILED);
    assertThat(invalidResultState.getErrorCode()).isEqualTo("result_invalid");
    assertThat(invalidResultState.getAttempt()).isEqualTo(1);
    assertThat(outboxRows(invalidResultJob.getId())).hasSize(1);

    // onFailed called once each for J, J' and J''.
    assertThat(handler.failedCalls())
        .containsExactlyInAnyOrder(
            new FailureCall(job.getId(), "storage_error"),
            new FailureCall(nonRetryableJob.getId(), "invalid_image"),
            new FailureCall(invalidResultJob.getId(), "result_invalid"));
  }

  private List<Map<String, Object>> outboxRows(UUID jobId) {
    return jdbc.queryForList(
        "SELECT outbox_id, job_id, attempt, delay_seconds, published_at"
            + " FROM job_outbox WHERE job_id = ?"
            + " ORDER BY created_at, outbox_id",
        jobId);
  }

  private UUID createDraftVersion(Account leader) {
    UUID groupId = org.createOrchestra(leader, "오케스트라-" + Ids.next());
    UUID scoreId = scores.createScore(leader, groupId, "악보-" + Ids.next());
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

  private static JobEvent startedEvent(
      UUID jobId,
      UUID versionId,
      int attempt,
      Instant startedAt,
      Instant occurredAt,
      String workerVersion) {
    return new JobEvent(
        jobId,
        JobType.RECOGNITION,
        versionId,
        attempt,
        JobEventType.STARTED,
        workerVersion,
        startedAt,
        occurredAt,
        null,
        null);
  }

  private static JobEvent succeededEvent(
      UUID jobId,
      UUID versionId,
      int attempt,
      Instant startedAt,
      Instant occurredAt,
      String workerVersion) {
    return new JobEvent(
        jobId,
        JobType.RECOGNITION,
        versionId,
        attempt,
        JobEventType.SUCCEEDED,
        workerVersion,
        startedAt,
        occurredAt,
        Map.of(),
        null);
  }

  private static JobEvent failedEvent(
      UUID jobId,
      UUID versionId,
      int attempt,
      Instant startedAt,
      Instant occurredAt,
      String workerVersion,
      String code,
      boolean retryable) {
    return new JobEvent(
        jobId,
        JobType.RECOGNITION,
        versionId,
        attempt,
        JobEventType.FAILED,
        workerVersion,
        startedAt,
        occurredAt,
        null,
        new JobError(code, retryable));
  }

  record FailureCall(UUID jobId, String errorCode) {}

  static final class ConfigurableRecognitionHandler implements JobResultHandler {

    private final List<UUID> appliedJobIds = new CopyOnWriteArrayList<>();
    private final List<FailureCall> failedCalls = new CopyOnWriteArrayList<>();
    private final Set<UUID> invalidVersions = ConcurrentHashMap.newKeySet();

    @Override
    public JobType handles() {
      return JobType.RECOGNITION;
    }

    @Override
    public void apply(JobView job, JobOutcome outcome) {
      if (invalidVersions.contains(job.versionId())) {
        throw new ResultInvalidException("Invalid notation for version " + job.versionId());
      }
      appliedJobIds.add(job.jobId());
    }

    @Override
    public void onFailed(JobView job, String errorCode) {
      failedCalls.add(new FailureCall(job.jobId(), errorCode));
    }

    void failVersionAsInvalid(UUID versionId) {
      invalidVersions.add(versionId);
    }

    List<UUID> appliedJobIds() {
      return List.copyOf(appliedJobIds);
    }

    List<FailureCall> failedCalls() {
      return List.copyOf(failedCalls);
    }

    void reset() {
      appliedJobIds.clear();
      failedCalls.clear();
      invalidVersions.clear();
    }
  }

  @TestConfiguration
  static class TestHandlerConfig {

    @Bean
    ConfigurableRecognitionHandler configurableRecognitionHandler() {
      return new ConfigurableRecognitionHandler();
    }

    @Bean
    @Primary
    JobService testJobService(
        ProcessingJobRepository jobs,
        JobOutboxRepository outbox,
        OutboxJobDispatcher dispatcher,
        ConfigurableRecognitionHandler handler,
        JobsProperties properties,
        Clock clock) {
      return new JobService(jobs, outbox, dispatcher, List.of(handler), properties, clock);
    }
  }
}
