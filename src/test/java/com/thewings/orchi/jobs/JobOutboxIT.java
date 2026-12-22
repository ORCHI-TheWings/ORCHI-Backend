package com.thewings.orchi.jobs;

import static org.assertj.core.api.Assertions.assertThat;

import com.thewings.orchi.common.id.Ids;
import com.thewings.orchi.common.storage.ObjectStore;
import com.thewings.orchi.infra.s3.StorageProperties;
import com.thewings.orchi.support.AuthFixtures;
import com.thewings.orchi.support.AuthFixtures.Account;
import com.thewings.orchi.support.IntegrationTestBase;
import com.thewings.orchi.support.JobFixtures;
import com.thewings.orchi.support.OrgFixtures;
import com.thewings.orchi.support.ScoreFixtures;
import com.thewings.orchi.support.StorageFixtures;
import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import software.amazon.awssdk.services.s3.S3Client;
import tools.jackson.databind.ObjectMapper;

/** AT-71: production OutboxJobDispatcher writes outbox rows only for configured dispatch types. */
class JobOutboxIT extends IntegrationTestBase {

  @Autowired JobService jobService;
  @Autowired ObjectStore objectStore;
  @Autowired S3Client s3Client;
  @Autowired StorageProperties storageProperties;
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
  }

  /** AT-71: recognition submit writes an outbox row in the same tx; other types write none. */
  @Test
  void submitWritesOutboxRowOnlyForDispatchTypes() {
    Account user = auth.newAccount("at71-user");
    UUID versionId = createDraftVersion(user);
    TransactionTemplate tx = new TransactionTemplate(txManager);

    // 1) Roll back recognition submit -> 0 job rows and 0 outbox rows.
    tx.executeWithoutResult(
        status -> {
          jobService.submit(JobType.RECOGNITION, versionId, null);
          status.setRollbackOnly();
        });
    assertThat(jobCountForVersion(versionId)).isZero();
    assertThat(outboxRowsForVersion(versionId)).isEmpty();

    // 2) Commit recognition submit -> 1 outbox row (attempt 1, delay_seconds 0, published_at null).
    ProcessingJob recognition =
        tx.execute(status -> jobService.submit(JobType.RECOGNITION, versionId, null));
    assertThat(recognition).isNotNull();

    List<Map<String, Object>> afterRecognition = outboxRowsForVersion(versionId);
    assertThat(afterRecognition).hasSize(1);
    Map<String, Object> row = afterRecognition.getFirst();
    assertThat(row.get("job_id")).isEqualTo(recognition.getId());
    assertThat(row.get("attempt")).isEqualTo(1);
    assertThat(row.get("delay_seconds")).isEqualTo(0);
    assertThat(row.get("published_at")).isNull();

    // 3) Commit ACCOMPANIMENT and PDF_EXPORT -> QUEUED, attempt 0, no new outbox rows.
    ProcessingJob accompaniment =
        tx.execute(status -> jobService.submit(JobType.ACCOMPANIMENT, versionId, null));
    ProcessingJob pdfExport =
        tx.execute(status -> jobService.submit(JobType.PDF_EXPORT, versionId, user.userId()));
    assertThat(accompaniment).isNotNull();
    assertThat(pdfExport).isNotNull();

    ProcessingJob reloadedAcc = jobService.get(accompaniment.getId());
    assertThat(reloadedAcc.getStatus()).isEqualTo(JobStatus.QUEUED);
    assertThat(reloadedAcc.getAttempt()).isZero();

    ProcessingJob reloadedPdf = jobService.get(pdfExport.getId());
    assertThat(reloadedPdf.getStatus()).isEqualTo(JobStatus.QUEUED);
    assertThat(reloadedPdf.getAttempt()).isZero();
    assertThat(reloadedPdf.getRequestedBy()).isEqualTo(user.userId());

    assertThat(outboxRowsForJob(accompaniment.getId())).isEmpty();
    assertThat(outboxRowsForJob(pdfExport.getId())).isEmpty();
    assertThat(outboxRowsForVersion(versionId)).hasSize(1);
  }

  @Test
  void jobFixturesSucceedsPdfAndStoresBytesInMinio() {
    Account user = auth.newAccount("pdf-fixture-user");
    UUID versionId = createDraftVersion(user);
    ProcessingJob pdfJob = jobService.submit(JobType.PDF_EXPORT, versionId, user.userId());

    JobFixtures jobFixtures =
        new JobFixtures(jobService, new StorageFixtures(s3Client, storageProperties));
    String key = "exports/" + pdfJob.getId() + ".pdf";
    jobFixtures.succeedPdf(pdfJob.getId(), key);

    ProcessingJob completed = jobService.get(pdfJob.getId());
    assertThat(completed.getStatus()).isEqualTo(JobStatus.SUCCEEDED);
    assertThat(completed.getResultRef()).isEqualTo(key);
    assertThat(objectStore.head(key)).isPresent();
    assertThat(objectStore.read(key, 1024))
        .startsWith((byte) '%', (byte) 'P', (byte) 'D', (byte) 'F');
  }

  private int jobCountForVersion(UUID versionId) {
    Integer count =
        jdbc.queryForObject(
            "SELECT count(*) FROM processing_job WHERE version_id = ?", Integer.class, versionId);
    return count == null ? 0 : count;
  }

  private List<Map<String, Object>> outboxRowsForVersion(UUID versionId) {
    return jdbc.queryForList(
        "SELECT o.outbox_id, o.job_id, o.attempt, o.delay_seconds, o.published_at"
            + " FROM job_outbox o"
            + " JOIN processing_job j ON j.job_id = o.job_id"
            + " WHERE j.version_id = ?"
            + " ORDER BY o.created_at, o.outbox_id",
        versionId);
  }

  private List<Map<String, Object>> outboxRowsForJob(UUID jobId) {
    return jdbc.queryForList(
        "SELECT outbox_id, job_id, attempt, delay_seconds, published_at"
            + " FROM job_outbox WHERE job_id = ?",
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
