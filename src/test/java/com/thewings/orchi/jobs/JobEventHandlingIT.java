package com.thewings.orchi.jobs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.thewings.orchi.common.id.Ids;
import com.thewings.orchi.support.AuthFixtures;
import com.thewings.orchi.support.AuthFixtures.Account;
import com.thewings.orchi.support.IntegrationTestBase;
import com.thewings.orchi.support.OrgFixtures;
import com.thewings.orchi.support.ScoreFixtures;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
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
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

/** AT-72, AT-73: worker event attempt rules, retry redispatch and result_invalid handling. */
@Import(JobEventHandlingIT.TestHandlerConfig.class)
class JobEventHandlingIT extends IntegrationTestBase {

  private static final String WORKER_VERSION =
      "orchi-ai-worker/0.2.0 restoration/0.1.0 recognition/0.1.0";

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

    // 1) J1: STARTED(attempt 2) -> IGNORED, J1 completely unchanged.
    JobView j1Initial = JobView.of(jobService.get(j1.getId()));
    assertThat(jobService.onEvent(startedEvent(j1.getId(), versionId, 2, s1, s1, WORKER_VERSION)))
        .isEqualTo(EventResult.IGNORED);
    assertThat(JobView.of(jobService.get(j1.getId()))).isEqualTo(j1Initial);

    // 2) J1: STARTED(attempt 1, S1, W) -> APPLIED, RUNNING, attempt 1, startedAt S1, workerVersion
    // W.
    assertThat(jobService.onEvent(startedEvent(j1.getId(), versionId, 1, s1, s1, WORKER_VERSION)))
        .isEqualTo(EventResult.APPLIED);
    JobView j1Running = JobView.of(jobService.get(j1.getId()));
    assertThat(j1Running.status()).isEqualTo(JobStatus.RUNNING);
    assertThat(j1Running.attempt()).isEqualTo(1);
    assertThat(j1Running.startedAt()).isEqualTo(s1);
    assertThat(j1Running.workerVersion()).isEqualTo(WORKER_VERSION);
    assertThat(j1Running.finishedAt()).isNull();
    assertThat(j1Running.resultRef()).isNull();
    assertThat(j1Running.errorCode()).isNull();

    // 3) J1: duplicate STARTED(attempt 1) -> IGNORED, J1 completely unchanged.
    assertThat(
            jobService.onEvent(
                startedEvent(
                    j1.getId(),
                    versionId,
                    1,
                    s1.plusSeconds(5),
                    s1.plusSeconds(5),
                    "other-worker/9.9")))
        .isEqualTo(EventResult.IGNORED);
    assertThat(JobView.of(jobService.get(j1.getId()))).isEqualTo(j1Running);

    // 4) J1: SUCCEEDED(attempt 1) -> APPLIED, SUCCEEDED, resultRef prefix, finishedAt, apply 1x.
    assertThat(
            jobService.onEvent(
                succeededEvent(j1.getId(), versionId, 1, s1, s1.plusSeconds(30), WORKER_VERSION)))
        .isEqualTo(EventResult.APPLIED);
    JobView j1Succeeded = JobView.of(jobService.get(j1.getId()));
    assertThat(j1Succeeded.status()).isEqualTo(JobStatus.SUCCEEDED);
    assertThat(j1Succeeded.resultRef())
        .isEqualTo("recognition/" + versionId + "/" + j1.getId() + "/1/");
    assertThat(j1Succeeded.finishedAt()).isEqualTo(NOW);
    assertThat(j1Succeeded.errorCode()).isNull();
    assertThat(handler.appliedJobIds()).hasSize(1).containsExactly(j1.getId());

    // 5) J1: FAILED(attempt 1, retryable false) -> IGNORED, J1 completely unchanged.
    assertThat(
            jobService.onEvent(
                failedEvent(
                    j1.getId(),
                    versionId,
                    1,
                    s1,
                    s1.plusSeconds(35),
                    "other-worker/9.9",
                    "invalid_image",
                    false)))
        .isEqualTo(EventResult.IGNORED);
    assertThat(JobView.of(jobService.get(j1.getId()))).isEqualTo(j1Succeeded);
    assertThat(handler.failedCalls()).isEmpty();

    // 6) J2: SUCCEEDED(attempt 1, S2) without STARTED -> APPLIED, SUCCEEDED, attempt 1, startedAt
    // S2.
    assertThat(
            jobService.onEvent(
                succeededEvent(j2.getId(), versionId, 1, s2, s2.plusSeconds(20), WORKER_VERSION)))
        .isEqualTo(EventResult.APPLIED);
    JobView j2Succeeded = JobView.of(jobService.get(j2.getId()));
    assertThat(j2Succeeded.status()).isEqualTo(JobStatus.SUCCEEDED);
    assertThat(j2Succeeded.attempt()).isEqualTo(1);
    assertThat(j2Succeeded.startedAt()).isEqualTo(s2);
    assertThat(j2Succeeded.finishedAt()).isEqualTo(NOW);
    assertThat(j2Succeeded.resultRef())
        .isEqualTo("recognition/" + versionId + "/" + j2.getId() + "/1/");
    assertThat(j2Succeeded.workerVersion()).isEqualTo(WORKER_VERSION);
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

  /** STARTED without startedAt is rejected by JobEvent; valid startedAt is timed out by sweep. */
  @Test
  void startedEventRequiresStartedAtAndValidStartedAtIsTimedOutBySweep() {
    Account leader = auth.newAccount("started-null-leader");
    UUID versionId = createDraftVersion(leader);
    ProcessingJob job = jobService.submit(JobType.RECOGNITION, versionId, null);

    assertThatThrownBy(() -> startedEvent(job.getId(), versionId, 1, null, NOW, WORKER_VERSION))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("startedAt");

    assertThat(
            jobService.onEvent(startedEvent(job.getId(), versionId, 1, NOW, NOW, WORKER_VERSION)))
        .isEqualTo(EventResult.APPLIED);
    JobView running = JobView.of(jobService.get(job.getId()));
    assertThat(running.status()).isEqualTo(JobStatus.RUNNING);
    assertThat(running.attempt()).isEqualTo(1);
    assertThat(running.startedAt()).isEqualTo(NOW);

    int swept = jobService.sweep(NOW.plus(Duration.ofMinutes(11)));
    assertThat(swept).isGreaterThanOrEqualTo(1);

    JobView afterSweep = JobView.of(jobService.get(job.getId()));
    assertThat(afterSweep.status()).isEqualTo(JobStatus.QUEUED);
    assertThat(afterSweep.attempt()).isEqualTo(1);
    List<Map<String, Object>> rows = outboxRows(job.getId());
    assertThat(rows).hasSize(2);
    assertThat(rows.get(1).get("attempt")).isEqualTo(2);
    assertThat(rows.get(1).get("delay_seconds")).isEqualTo(30);
  }

  /**
   * Out-of-range worker startedAt (before requestedAt or beyond clock + clockSkewTolerance) is
   * clamped to the backend clock; in-range values are kept verbatim.
   */
  @Test
  void workerStartedAtClampsOutOfRangeAndKeepsInRange() {
    Account leader = auth.newAccount("started-clamp-leader");

    // 1) Far-future startedAt (> NOW + 5m) -> clamped to NOW, so sweep times it out after 10m.
    UUID futureVersion = createDraftVersion(leader);
    ProcessingJob futureJob = jobService.submit(JobType.RECOGNITION, futureVersion, null);
    assertThat(
            jobService.onEvent(
                startedEvent(
                    futureJob.getId(),
                    futureVersion,
                    1,
                    NOW.plus(Duration.ofHours(2)),
                    NOW,
                    WORKER_VERSION)))
        .isEqualTo(EventResult.APPLIED);
    assertThat(jobService.get(futureJob.getId()).getStartedAt()).isEqualTo(NOW);

    int swept = jobService.sweep(NOW.plus(Duration.ofMinutes(11)));
    assertThat(swept).isGreaterThanOrEqualTo(1);
    JobView futureAfterSweep = JobView.of(jobService.get(futureJob.getId()));
    assertThat(futureAfterSweep.status()).isEqualTo(JobStatus.QUEUED);
    assertThat(futureAfterSweep.attempt()).isEqualTo(1);
    assertThat(outboxRows(futureJob.getId())).hasSize(2);

    // 2) Past startedAt before requestedAt -> clamped to NOW, so sweep(NOW) does not time it out.
    UUID pastVersion = createDraftVersion(leader);
    ProcessingJob pastJob = jobService.submit(JobType.RECOGNITION, pastVersion, null);
    assertThat(
            jobService.onEvent(
                startedEvent(
                    pastJob.getId(),
                    pastVersion,
                    1,
                    NOW.minus(Duration.ofMinutes(20)),
                    NOW,
                    WORKER_VERSION)))
        .isEqualTo(EventResult.APPLIED);
    assertThat(jobService.get(pastJob.getId()).getStartedAt()).isEqualTo(NOW);
    assertThat(jobService.sweep(NOW)).isZero();
    assertThat(jobService.get(pastJob.getId()).getStatus()).isEqualTo(JobStatus.RUNNING);

    // 3a) In-range startedAt between requestedAt and NOW -> kept verbatim.
    UUID inRangePastVersion = createDraftVersion(leader);
    ProcessingJob inRangePastJob = jobService.submit(JobType.RECOGNITION, inRangePastVersion, null);
    jdbc.update(
        "UPDATE processing_job SET requested_at = ? WHERE job_id = ?",
        Timestamp.from(NOW.minus(Duration.ofMinutes(2))),
        inRangePastJob.getId());
    Instant reportedBetween = NOW.minus(Duration.ofMinutes(1));
    assertThat(
            jobService.onEvent(
                startedEvent(
                    inRangePastJob.getId(),
                    inRangePastVersion,
                    1,
                    reportedBetween,
                    NOW,
                    WORKER_VERSION)))
        .isEqualTo(EventResult.APPLIED);
    assertThat(jobService.get(inRangePastJob.getId()).getStartedAt()).isEqualTo(reportedBetween);

    // 3b) In-range startedAt within +clockSkewTolerance (NOW + 4m <= NOW + 5m) -> kept verbatim.
    UUID inRangeFutureVersion = createDraftVersion(leader);
    ProcessingJob inRangeFutureJob =
        jobService.submit(JobType.RECOGNITION, inRangeFutureVersion, null);
    Instant reportedWithinSkew = NOW.plus(Duration.ofMinutes(4));
    assertThat(
            jobService.onEvent(
                startedEvent(
                    inRangeFutureJob.getId(),
                    inRangeFutureVersion,
                    1,
                    reportedWithinSkew,
                    NOW,
                    WORKER_VERSION)))
        .isEqualTo(EventResult.APPLIED);
    assertThat(jobService.get(inRangeFutureJob.getId()).getStartedAt())
        .isEqualTo(reportedWithinSkew);

    // Clean up RUNNING jobs so they do not affect other tests sharing this DB.
    jobService.fail(pastJob.getId(), "cleanup");
    jobService.fail(inRangePastJob.getId(), "cleanup");
    jobService.fail(inRangeFutureJob.getId(), "cleanup");
  }

  /** markRunning advances attempt to attempt + 1 so subsequent events for that attempt apply. */
  @Test
  void markRunningBumpsAttemptSoEventCanCompleteJob() {
    Account leader = auth.newAccount("mark-running-attempt-leader");
    UUID versionId = createDraftVersion(leader);
    ProcessingJob job = jobService.submit(JobType.RECOGNITION, versionId, null);

    jobService.markRunning(job.getId(), NOW);
    JobView running = JobView.of(jobService.get(job.getId()));
    assertThat(running.status()).isEqualTo(JobStatus.RUNNING);
    assertThat(running.attempt()).isEqualTo(1);
    assertThat(running.startedAt()).isEqualTo(NOW);

    // Calling markRunning again is idempotent and does not bump attempt further.
    jobService.markRunning(job.getId(), NOW.plusSeconds(5));
    assertThat(JobView.of(jobService.get(job.getId()))).isEqualTo(running);

    // Duplicate STARTED for attempt 1 is ignored, and SUCCEEDED for attempt 1 completes the job.
    assertThat(
            jobService.onEvent(startedEvent(job.getId(), versionId, 1, NOW, NOW, WORKER_VERSION)))
        .isEqualTo(EventResult.IGNORED);
    assertThat(
            jobService.onEvent(
                succeededEvent(
                    job.getId(), versionId, 1, NOW, NOW.plusSeconds(10), WORKER_VERSION)))
        .isEqualTo(EventResult.APPLIED);

    JobView succeeded = JobView.of(jobService.get(job.getId()));
    assertThat(succeeded.status()).isEqualTo(JobStatus.SUCCEEDED);
    assertThat(succeeded.attempt()).isEqualTo(1);
    assertThat(succeeded.resultRef())
        .isEqualTo("recognition/" + versionId + "/" + job.getId() + "/1/");
    assertThat(succeeded.finishedAt()).isEqualTo(NOW);
    assertThat(handler.appliedJobIds()).containsExactly(job.getId());
  }

  /** Sweep runs each job in its own transaction: a throwing onFailed does not roll back others. */
  @Test
  void sweepIsolatesPerJobFailureWhenOnFailedThrows() {
    Account leader = auth.newAccount("sweep-isolation-leader");
    Instant now = NOW;

    UUID failingVersion = createDraftVersion(leader);
    ProcessingJob failingR3 = jobService.submit(JobType.RECOGNITION, failingVersion, null);
    markRunningInDb(failingR3.getId(), 3, now.minus(Duration.ofMinutes(11)));
    handler.throwOnFailedForVersion(failingVersion);

    UUID okR3Version = createDraftVersion(leader);
    final ProcessingJob okR3 = jobService.submit(JobType.RECOGNITION, okR3Version, null);
    markRunningInDb(okR3.getId(), 3, now.minus(Duration.ofMinutes(11)));

    UUID okR1Version = createDraftVersion(leader);
    final ProcessingJob okR1 = jobService.submit(JobType.RECOGNITION, okR1Version, null);
    markRunningInDb(okR1.getId(), 1, now.minus(Duration.ofMinutes(11)));

    UUID okQ1Version = createDraftVersion(leader);
    final ProcessingJob okQ1 = jobService.submit(JobType.RECOGNITION, okQ1Version, null);
    jdbc.update(
        "UPDATE job_outbox SET created_at = ?, published_at = ? WHERE job_id = ?",
        Timestamp.from(now.minus(Duration.ofMinutes(35))),
        Timestamp.from(now.minus(Duration.ofMinutes(31))),
        okQ1.getId());

    JobView failingBefore = JobView.of(jobService.get(failingR3.getId()));
    List<Map<String, Object>> failingOutboxBefore = outboxRows(failingR3.getId());

    int handled = jobService.sweep(now);
    assertThat(handled).isEqualTo(3);

    // The failing job's transaction rolled back cleanly.
    assertThat(JobView.of(jobService.get(failingR3.getId()))).isEqualTo(failingBefore);
    assertThat(outboxRows(failingR3.getId())).isEqualTo(failingOutboxBefore);

    // Other timed-out and stale queued jobs were still committed in their own transactions.
    JobView okR3After = JobView.of(jobService.get(okR3.getId()));
    assertThat(okR3After.status()).isEqualTo(JobStatus.FAILED);
    assertThat(okR3After.errorCode()).isEqualTo("timeout");
    assertThat(handler.failedCalls()).contains(new FailureCall(okR3.getId(), "timeout"));

    JobView okR1After = JobView.of(jobService.get(okR1.getId()));
    assertThat(okR1After.status()).isEqualTo(JobStatus.QUEUED);
    assertThat(okR1After.attempt()).isEqualTo(1);
    assertThat(outboxRows(okR1.getId())).hasSize(2);

    JobView okQ1After = JobView.of(jobService.get(okQ1.getId()));
    assertThat(okQ1After.status()).isEqualTo(JobStatus.QUEUED);
    assertThat(outboxRows(okQ1.getId())).hasSize(2);

    // Clean up failingR3 so it does not affect subsequent tests sharing this database.
    handler.reset();
    jobService.fail(failingR3.getId(), "cleanup");
  }

  private void markRunningInDb(UUID jobId, int attempt, Instant startedAt) {
    jdbc.update(
        "UPDATE processing_job"
            + " SET status = 'RUNNING', attempt = ?, started_at = ?"
            + " WHERE job_id = ?",
        attempt,
        Timestamp.from(startedAt),
        jobId);
    jdbc.update(
        "UPDATE job_outbox SET published_at = ? WHERE job_id = ?",
        Timestamp.from(startedAt.minusSeconds(5)),
        jobId);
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

  static final class ConfigurableRecognitionHandler {

    private final List<UUID> appliedJobIds = new CopyOnWriteArrayList<>();
    private final List<FailureCall> failedCalls = new CopyOnWriteArrayList<>();
    private final Set<UUID> invalidVersions = ConcurrentHashMap.newKeySet();
    private final Set<UUID> throwingOnFailedVersions = ConcurrentHashMap.newKeySet();

    JobResultHandler asHandler() {
      return new JobResultHandler() {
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
          if (throwingOnFailedVersions.contains(job.versionId())) {
            throw new IllegalStateException("Simulated onFailed failure for " + job.jobId());
          }
          failedCalls.add(new FailureCall(job.jobId(), errorCode));
        }
      };
    }

    void failVersionAsInvalid(UUID versionId) {
      invalidVersions.add(versionId);
    }

    void throwOnFailedForVersion(UUID versionId) {
      throwingOnFailedVersions.add(versionId);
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
      throwingOnFailedVersions.clear();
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
        Clock clock,
        PlatformTransactionManager txManager) {
      return new JobService(
          jobs, outbox, dispatcher, List.of(handler.asHandler()), properties, clock, txManager);
    }
  }
}
