package com.thewings.orchi.jobs;

import static org.assertj.core.api.Assertions.assertThat;

import com.thewings.orchi.common.id.Ids;
import com.thewings.orchi.support.AuthFixtures;
import com.thewings.orchi.support.AuthFixtures.Account;
import com.thewings.orchi.support.IntegrationTestBase;
import com.thewings.orchi.support.OrgFixtures;
import com.thewings.orchi.support.ScoreFixtures;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** AT-29, AT-30, AT-31: job submission transactions, idempotent terminal transitions, PDF reuse. */
@Import(JobServiceIT.TestHooks.class)
class JobServiceIT extends IntegrationTestBase {

  @Autowired JobService jobService;
  @Autowired RecordingDispatcher recordingDispatcher;
  @Autowired RecordingRecognitionHandler recordingHandler;
  @Autowired PlatformTransactionManager txManager;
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
    recordingDispatcher.clear();
    recordingHandler.clear();
  }

  /** AT-29: submit joins the caller's transaction and invokes the dispatcher. */
  @Test
  void submitJoinsCallerTransaction() {
    Account leader = auth.newAccount("at29-leader");
    UUID versionId = createDraftVersion(leader);
    TransactionTemplate tx = new TransactionTemplate(txManager);

    // 1) Roll back inside caller transaction -> 0 persisted job rows.
    tx.executeWithoutResult(
        status -> {
          jobService.submit(JobType.RECOGNITION, versionId, null);
          status.setRollbackOnly();
        });
    Integer afterRollback =
        jdbc.queryForObject(
            "SELECT count(*) FROM processing_job WHERE version_id = ?", Integer.class, versionId);
    assertThat(afterRollback).isZero();

    // 2) Commit -> 1 QUEUED row with expected defaults; dispatcher called once for that job.
    recordingDispatcher.clear();
    ProcessingJob committed =
        tx.execute(status -> jobService.submit(JobType.RECOGNITION, versionId, null));
    assertThat(committed).isNotNull();

    Integer afterCommit =
        jdbc.queryForObject(
            "SELECT count(*) FROM processing_job WHERE version_id = ?", Integer.class, versionId);
    assertThat(afterCommit).isEqualTo(1);

    ProcessingJob reloaded = jobService.get(committed.getId());
    assertThat(reloaded.getJobType()).isEqualTo(JobType.RECOGNITION);
    assertThat(reloaded.getVersionId()).isEqualTo(versionId);
    assertThat(reloaded.getStatus()).isEqualTo(JobStatus.QUEUED);
    assertThat(reloaded.getAttempt()).isZero();
    assertThat(reloaded.getRequestedBy()).isNull();
    assertThat(reloaded.getWorkerVersion()).isEqualTo(ProcessingJob.UNASSIGNED_WORKER_VERSION);
    assertThat(reloaded.getRequestedAt()).isEqualTo(NOW);

    assertThat(recordingDispatcher.calls()).hasSize(1);
    DispatchCall call = recordingDispatcher.calls().getFirst();
    assertThat(call.job().jobId()).isEqualTo(committed.getId());
    assertThat(call.delay()).isEqualTo(Duration.ZERO);
  }

  /** AT-30: handler runs at most once per job and terminal jobs ignore further transitions. */
  @Test
  void resultAppliedOnceAndTerminalJobsIgnored() {
    Account leader = auth.newAccount("at30-leader");
    UUID versionId = createDraftVersion(leader);

    ProcessingJob j1 = jobService.submit(JobType.RECOGNITION, versionId, null);
    final ProcessingJob j2 = jobService.submit(JobType.RECOGNITION, versionId, null);
    JobOutcome outcome =
        new JobOutcome(
            "recognition/" + versionId + "/" + j1.getId() + "/1/", "worker/1.0", Map.of());

    // 1) succeed(J1) twice -> handler apply called once, J1 SUCCEEDED with finishedAt.
    jobService.succeed(j1.getId(), outcome);
    jobService.succeed(j1.getId(), outcome);
    assertThat(recordingHandler.appliedJobIds()).containsExactly(j1.getId());
    JobView j1AfterSucceed = JobView.of(jobService.get(j1.getId()));
    assertThat(j1AfterSucceed.status()).isEqualTo(JobStatus.SUCCEEDED);
    assertThat(j1AfterSucceed.finishedAt()).isEqualTo(NOW);
    assertThat(j1AfterSucceed.resultRef()).isEqualTo(outcome.resultRef());
    assertThat(j1AfterSucceed.workerVersion()).isEqualTo("worker/1.0");
    assertThat(j1AfterSucceed.errorCode()).isNull();

    // 2) fail(J1, "x") -> ignored, J1 completely unchanged.
    jobService.fail(j1.getId(), "x");
    assertThat(JobView.of(jobService.get(j1.getId()))).isEqualTo(j1AfterSucceed);
    assertThat(recordingHandler.failedJobIds()).isEmpty();

    // 3) fail(J2, "invalid_image") -> J2 FAILED with errorCode invalid_image.
    jobService.fail(j2.getId(), "invalid_image");
    JobView j2AfterFail = JobView.of(jobService.get(j2.getId()));
    assertThat(j2AfterFail.status()).isEqualTo(JobStatus.FAILED);
    assertThat(j2AfterFail.errorCode()).isEqualTo("invalid_image");
    assertThat(j2AfterFail.finishedAt()).isEqualTo(NOW);
    assertThat(j2AfterFail.resultRef()).isNull();
    assertThat(recordingHandler.failedJobIds()).containsExactly(j2.getId());

    // 4) succeed(J2, outcome) -> ignored, J2 completely unchanged and apply not called again.
    jobService.succeed(j2.getId(), outcome);
    assertThat(JobView.of(jobService.get(j2.getId()))).isEqualTo(j2AfterFail);
    assertThat(recordingHandler.appliedJobIds()).containsExactly(j1.getId());
  }

  /** AT-31: findReusable returns QUEUED, RUNNING and SUCCEEDED-with-resultRef PDF jobs only. */
  @Test
  void findReusableFollowsPdfReuseRule() {
    Account leader = auth.newAccount("at31-leader");
    UUID v1 = createDraftVersion(leader);
    UUID v2 = createDraftVersion(leader);
    UUID v3 = createDraftVersion(leader);
    UUID v4 = createDraftVersion(leader);
    UUID v5 = createDraftVersion(leader);

    final ProcessingJob j1 = jobService.submit(JobType.PDF_EXPORT, v1, leader.userId());

    ProcessingJob j2 = jobService.submit(JobType.PDF_EXPORT, v2, leader.userId());
    jobService.markRunning(j2.getId(), NOW);

    ProcessingJob j3 = jobService.submit(JobType.PDF_EXPORT, v3, leader.userId());
    jobService.succeed(j3.getId(), new JobOutcome("exports/v3.pdf", "pdf/1.0", Map.of()));

    ProcessingJob j4 = jobService.submit(JobType.PDF_EXPORT, v4, leader.userId());
    jobService.succeed(j4.getId(), new JobOutcome(null, "pdf/1.0", Map.of()));

    ProcessingJob j5 = jobService.submit(JobType.PDF_EXPORT, v5, leader.userId());
    jobService.fail(j5.getId(), "render_failed");

    assertThat(jobService.findReusable(JobType.PDF_EXPORT, v1))
        .map(ProcessingJob::getId)
        .contains(j1.getId());
    assertThat(jobService.findReusable(JobType.PDF_EXPORT, v2))
        .map(ProcessingJob::getId)
        .contains(j2.getId());
    assertThat(jobService.findReusable(JobType.PDF_EXPORT, v3))
        .map(ProcessingJob::getId)
        .contains(j3.getId());
    assertThat(jobService.findReusable(JobType.PDF_EXPORT, v4)).isEmpty();
    assertThat(jobService.findReusable(JobType.PDF_EXPORT, v5)).isEmpty();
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

  record DispatchCall(JobView job, Duration delay) {}

  static final class RecordingDispatcher implements JobDispatcher {

    private final List<DispatchCall> calls = new CopyOnWriteArrayList<>();

    @Override
    public void dispatch(JobView job, Duration delay) {
      calls.add(new DispatchCall(job, delay));
    }

    List<DispatchCall> calls() {
      return List.copyOf(calls);
    }

    void clear() {
      calls.clear();
    }
  }

  static final class RecordingRecognitionHandler {

    private final List<UUID> appliedJobIds = new CopyOnWriteArrayList<>();
    private final List<UUID> failedJobIds = new CopyOnWriteArrayList<>();

    JobResultHandler asHandler() {
      return new JobResultHandler() {
        @Override
        public JobType handles() {
          return JobType.RECOGNITION;
        }

        @Override
        public void apply(JobView job, JobOutcome outcome) {
          appliedJobIds.add(job.jobId());
        }

        @Override
        public void onFailed(JobView job, String errorCode) {
          failedJobIds.add(job.jobId());
        }
      };
    }

    List<UUID> appliedJobIds() {
      return List.copyOf(appliedJobIds);
    }

    List<UUID> failedJobIds() {
      return List.copyOf(failedJobIds);
    }

    void clear() {
      appliedJobIds.clear();
      failedJobIds.clear();
    }
  }

  @TestConfiguration
  static class TestHooks {

    @Bean
    @Primary
    RecordingDispatcher recordingDispatcher() {
      return new RecordingDispatcher();
    }

    @Bean
    RecordingRecognitionHandler recordingRecognitionHandler() {
      return new RecordingRecognitionHandler();
    }

    @Bean
    @Primary
    JobService testJobService(
        ProcessingJobRepository jobs,
        JobOutboxRepository outbox,
        RecordingDispatcher dispatcher,
        RecordingRecognitionHandler handler,
        JobsProperties properties,
        Clock clock,
        PlatformTransactionManager txManager) {
      return new JobService(
          jobs, outbox, dispatcher, List.of(handler.asHandler()), properties, clock, txManager);
    }
  }
}
