package com.thewings.orchi.jobs;

import static org.assertj.core.api.Assertions.assertThat;

import com.thewings.orchi.common.id.Ids;
import com.thewings.orchi.support.AuthFixtures;
import com.thewings.orchi.support.AuthFixtures.Account;
import com.thewings.orchi.support.IntegrationTestBase;
import com.thewings.orchi.support.OrgFixtures;
import com.thewings.orchi.support.ScoreFixtures;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

/** AT-74: watchdog sweep times out stale RUNNING jobs and redispatches lost QUEUED requests. */
class JobWatchdogIT extends IntegrationTestBase {

  @Autowired JobService jobService;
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
  }

  /** AT-74: sweep handles timed-out RUNNING jobs and stale published QUEUED jobs idempotently. */
  @Test
  void sweepTimesOutRunningAndRedispatchesLostRequests() {
    Account leader = auth.newAccount("at74-leader");
    Instant now = NOW;

    // R1: RUNNING, attempt 1, startedAt T-11m -> timed out, requeued with attempt 1, outbox (2,
    // 30s).
    UUID r1 = createRunningJob(leader, 1, now.minus(Duration.ofMinutes(11)));
    // R2: RUNNING, attempt 1, startedAt T-9m -> untouched.
    UUID r2 = createRunningJob(leader, 1, now.minus(Duration.ofMinutes(9)));
    // R3: RUNNING, attempt 3, startedAt T-11m -> timed out at max attempts -> FAILED timeout.
    UUID r3 = createRunningJob(leader, 3, now.minus(Duration.ofMinutes(11)));

    // Q1: QUEUED, attempt 0, outbox (attempt 1) published at T-31m -> redispatched (attempt 1,
    // delay 0, published_at null).
    UUID q1 =
        createQueuedJobWithOutbox(
            leader, now.minus(Duration.ofMinutes(35)), now.minus(Duration.ofMinutes(31)));
    // Q2: QUEUED, outbox published at T-29m -> untouched.
    UUID q2 =
        createQueuedJobWithOutbox(
            leader, now.minus(Duration.ofMinutes(35)), now.minus(Duration.ofMinutes(29)));
    // Q3: QUEUED, outbox unpublished (created_at T-40m) -> untouched.
    UUID q3 = createQueuedJobWithOutbox(leader, now.minus(Duration.ofMinutes(40)), null);

    // A1: ACCOMPANIMENT, QUEUED, requestedAt T-2d, no outbox row -> untouched.
    UUID a1 = createAccompanimentJob(leader, now.minus(Duration.ofDays(2)));

    final JobSnapshot r2Before = snapshot(r2);
    final JobSnapshot q2Before = snapshot(q2);
    final JobSnapshot q3Before = snapshot(q3);
    final JobSnapshot a1Before = snapshot(a1);

    int firstCount = jobService.sweep(now);
    assertThat(firstCount).isEqualTo(3);

    // R1 -> QUEUED, attempt 1, new outbox row attempt 2, delay 30s, published_at null.
    ProcessingJob r1After = jobService.get(r1);
    assertThat(r1After.getStatus()).isEqualTo(JobStatus.QUEUED);
    assertThat(r1After.getAttempt()).isEqualTo(1);
    List<Map<String, Object>> r1Outbox = outboxRows(r1);
    assertThat(r1Outbox).hasSize(2);
    assertThat(r1Outbox.get(1).get("attempt")).isEqualTo(2);
    assertThat(r1Outbox.get(1).get("delay_seconds")).isEqualTo(30);
    assertThat(r1Outbox.get(1).get("published_at")).isNull();

    // R3 -> FAILED, errorCode timeout.
    ProcessingJob r3After = jobService.get(r3);
    assertThat(r3After.getStatus()).isEqualTo(JobStatus.FAILED);
    assertThat(r3After.getErrorCode()).isEqualTo("timeout");
    assertThat(r3After.getFinishedAt()).isEqualTo(now);

    // Q1 -> still QUEUED attempt 0, new outbox row attempt 1, delay 0, published_at null.
    ProcessingJob q1After = jobService.get(q1);
    assertThat(q1After.getStatus()).isEqualTo(JobStatus.QUEUED);
    assertThat(q1After.getAttempt()).isZero();
    List<Map<String, Object>> q1Outbox = outboxRows(q1);
    assertThat(q1Outbox).hasSize(2);
    assertThat(q1Outbox.get(1).get("attempt")).isEqualTo(1);
    assertThat(q1Outbox.get(1).get("delay_seconds")).isEqualTo(0);
    assertThat(q1Outbox.get(1).get("published_at")).isNull();

    // R2, Q2, Q3, A1 completely untouched (full job state and outbox rows equal to before sweep).
    assertThat(snapshot(r2)).isEqualTo(r2Before);
    assertThat(snapshot(q2)).isEqualTo(q2Before);
    assertThat(snapshot(q3)).isEqualTo(q3Before);
    assertThat(snapshot(a1)).isEqualTo(a1Before);

    // Snapshot all 7 jobs after first sweep, then verify second sweep changes nothing.
    final JobSnapshot r1Snapshot = snapshot(r1);
    final JobSnapshot r3Snapshot = snapshot(r3);
    final JobSnapshot q1Snapshot = snapshot(q1);

    int secondCount = jobService.sweep(now);
    assertThat(secondCount).isZero();
    assertThat(snapshot(r1)).isEqualTo(r1Snapshot);
    assertThat(snapshot(r2)).isEqualTo(r2Before);
    assertThat(snapshot(r3)).isEqualTo(r3Snapshot);
    assertThat(snapshot(q1)).isEqualTo(q1Snapshot);
    assertThat(snapshot(q2)).isEqualTo(q2Before);
    assertThat(snapshot(q3)).isEqualTo(q3Before);
    assertThat(snapshot(a1)).isEqualTo(a1Before);
  }

  /** Stale QUEUED dispatch-type jobs that have no outbox row at all are redispatched by sweep. */
  @Test
  void sweepRedispatchesStaleQueuedDispatchJobWithNoOutboxRow() {
    Account leader = auth.newAccount("orphan-queued-leader");
    Instant now = NOW;

    UUID orphanStale =
        createQueuedRecognitionJobWithoutOutbox(leader, now.minus(Duration.ofMinutes(31)));
    final UUID orphanFresh =
        createQueuedRecognitionJobWithoutOutbox(leader, now.minus(Duration.ofMinutes(29)));
    final JobSnapshot freshBefore = snapshot(orphanFresh);

    int firstCount = jobService.sweep(now);
    assertThat(firstCount).isEqualTo(1);

    JobView staleAfter = JobView.of(jobService.get(orphanStale));
    assertThat(staleAfter.status()).isEqualTo(JobStatus.QUEUED);
    assertThat(staleAfter.attempt()).isZero();
    List<Map<String, Object>> staleOutbox = outboxRows(orphanStale);
    assertThat(staleOutbox).hasSize(1);
    assertThat(staleOutbox.getFirst().get("attempt")).isEqualTo(1);
    assertThat(staleOutbox.getFirst().get("delay_seconds")).isEqualTo(0);
    assertThat(staleOutbox.getFirst().get("published_at")).isNull();

    assertThat(snapshot(orphanFresh)).isEqualTo(freshBefore);

    JobSnapshot staleSnapshot = snapshot(orphanStale);
    assertThat(jobService.sweep(now)).isZero();
    assertThat(snapshot(orphanStale)).isEqualTo(staleSnapshot);
    assertThat(snapshot(orphanFresh)).isEqualTo(freshBefore);
  }

  private UUID createQueuedRecognitionJobWithoutOutbox(Account leader, Instant requestedAt) {
    UUID versionId = createDraftVersion(leader);
    ProcessingJob job = jobService.submit(JobType.RECOGNITION, versionId, null);
    jdbc.update("DELETE FROM job_outbox WHERE job_id = ?", job.getId());
    jdbc.update(
        "UPDATE processing_job SET requested_at = ? WHERE job_id = ?",
        Timestamp.from(requestedAt),
        job.getId());
    return job.getId();
  }

  private JobSnapshot snapshot(UUID jobId) {
    return new JobSnapshot(JobView.of(jobService.get(jobId)), outboxRows(jobId));
  }

  private record JobSnapshot(JobView job, List<Map<String, Object>> outbox) {}

  private UUID createRunningJob(Account leader, int attempt, Instant startedAt) {
    UUID versionId = createDraftVersion(leader);
    ProcessingJob job = jobService.submit(JobType.RECOGNITION, versionId, null);
    jdbc.update(
        "UPDATE processing_job"
            + " SET status = 'RUNNING', attempt = ?, started_at = ?"
            + " WHERE job_id = ?",
        attempt,
        Timestamp.from(startedAt),
        job.getId());
    jdbc.update(
        "UPDATE job_outbox SET published_at = ? WHERE job_id = ?",
        Timestamp.from(startedAt.minusSeconds(5)),
        job.getId());
    return job.getId();
  }

  private UUID createQueuedJobWithOutbox(
      Account leader, Instant createdAt, Instant publishedAtOrNull) {
    UUID versionId = createDraftVersion(leader);
    ProcessingJob job = jobService.submit(JobType.RECOGNITION, versionId, null);
    jdbc.update(
        "UPDATE job_outbox SET created_at = ?, published_at = ? WHERE job_id = ?",
        Timestamp.from(createdAt),
        publishedAtOrNull == null ? null : Timestamp.from(publishedAtOrNull),
        job.getId());
    return job.getId();
  }

  private UUID createAccompanimentJob(Account leader, Instant requestedAt) {
    UUID versionId = createDraftVersion(leader);
    ProcessingJob job = jobService.submit(JobType.ACCOMPANIMENT, versionId, null);
    jdbc.update(
        "UPDATE processing_job SET requested_at = ? WHERE job_id = ?",
        Timestamp.from(requestedAt),
        job.getId());
    return job.getId();
  }

  private List<Map<String, Object>> outboxRows(UUID jobId) {
    return jdbc.queryForList(
        "SELECT outbox_id, job_id, attempt, delay_seconds, created_at, published_at"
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
}
