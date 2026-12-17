package com.thewings.orci.jobs.transport;

import com.thewings.orci.jobs.JobService;
import com.thewings.orci.jobs.JobStatus;
import com.thewings.orci.jobs.JobType;
import com.thewings.orci.jobs.JobView;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Polls unpublished {@code job_outbox} rows with {@code FOR UPDATE SKIP LOCKED}, builds and sends
 * {@code JobRequest} messages outside any database transaction, and stamps {@code published_at} in
 * a short per-row transaction (Contracts C8).
 *
 * <p>Permanent input-construction failures ({@link JobInputException}) transition the job to {@code
 * FAILED} with the specification section 5.3 error code and mark the outbox row handled so invalid
 * rows never starve subsequent valid jobs. Transient transport or storage failures leave the row
 * unpublished and stop the current batch immediately.
 */
public class OutboxRelay {

  private static final Logger LOG = LoggerFactory.getLogger(OutboxRelay.class);

  /** Maximum number of outbox rows claimed per {@link #relayOnce()} invocation. */
  public static final int BATCH_SIZE = 50;

  private final NamedParameterJdbcTemplate jdbc;
  private final TransactionTemplate tx;
  private final JobRequestFactory requestFactory;
  private final JobQueue jobQueue;
  private final JobService jobService;
  private final Clock clock;

  /**
   * Creates a relay wired with JDBC, transaction management, request factory, queue port and job
   * service.
   */
  public OutboxRelay(
      NamedParameterJdbcTemplate jdbc,
      PlatformTransactionManager transactionManager,
      JobRequestFactory requestFactory,
      JobQueue jobQueue,
      JobService jobService,
      Clock clock) {
    this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    this.tx =
        new TransactionTemplate(Objects.requireNonNull(transactionManager, "transactionManager"));
    this.requestFactory = Objects.requireNonNull(requestFactory, "requestFactory");
    this.jobQueue = Objects.requireNonNull(jobQueue, "jobQueue");
    this.jobService = Objects.requireNonNull(jobService, "jobService");
    this.clock = Objects.requireNonNull(clock, "clock");
  }

  /**
   * Claims up to {@value #BATCH_SIZE} unpublished outbox rows in a short transaction, then relays
   * each row without holding database locks across external I/O.
   *
   * <ul>
   *   <li>Stale rows (already published, missing job, job no longer {@code QUEUED}, or {@code
   *       row.attempt != job.attempt + 1}) are marked published without sending.
   *   <li>Permanent input-construction errors ({@link JobInputException}) fail the job via {@link
   *       JobService#fail(UUID, String)}, mark the outbox row handled, and continue the batch.
   *   <li>Transient send or storage errors leave the row unpublished and stop the batch
   *       immediately.
   * </ul>
   *
   * @return number of messages actually sent to the queue
   */
  public int relayOnce() {
    List<OutboxRow> batch = tx.execute(status -> claimUnpublishedBatch());
    if (batch == null || batch.isEmpty()) {
      return 0;
    }

    int published = 0;
    for (OutboxRow row : batch) {
      RowOutcome outcome = processRow(row);
      if (outcome == RowOutcome.SENT) {
        published++;
      } else if (outcome == RowOutcome.TRANSIENT_FAILURE) {
        break;
      }
    }
    return published;
  }

  private RowOutcome processRow(OutboxRow row) {
    Optional<JobView> currentJob = tx.execute(status -> checkCurrentOrMarkStale(row));
    if (currentJob == null || currentJob.isEmpty()) {
      return RowOutcome.SKIPPED;
    }

    JobView job = currentJob.get();
    String body;
    QueueRole targetQueue;
    try {
      body = requestFactory.create(job, row.attempt());
      targetQueue = requestFactory.targetQueue(job.type());
    } catch (JobInputException exception) {
      LOG.warn(
          "Permanent input failure for outbox row {} (job {}, code={}): {}",
          row.outboxId(),
          row.jobId(),
          exception.errorCode(),
          exception.getMessage());
      failJobAndMarkPublished(row.outboxId(), row.jobId(), exception.errorCode());
      return RowOutcome.FAILED_PERMANENT;
    } catch (RuntimeException exception) {
      LOG.warn(
          "Transient error preparing outbox row {} for job {} attempt {}; stopping batch",
          row.outboxId(),
          row.jobId(),
          row.attempt(),
          exception);
      return RowOutcome.TRANSIENT_FAILURE;
    }

    try {
      jobQueue.send(targetQueue, body, row.delaySeconds());
    } catch (RuntimeException exception) {
      LOG.warn(
          "Failed to send outbox row {} for job {} attempt {} to {}; stopping batch",
          row.outboxId(),
          row.jobId(),
          row.attempt(),
          targetQueue,
          exception);
      return RowOutcome.TRANSIENT_FAILURE;
    }

    tx.executeWithoutResult(status -> markPublished(row.outboxId()));
    return RowOutcome.SENT;
  }

  /**
   * Re-checks inside a short transaction that the outbox row is still unpublished and the job is
   * still {@code QUEUED} on the matching attempt; marks stale rows published immediately.
   */
  private Optional<JobView> checkCurrentOrMarkStale(OutboxRow row) {
    if (!isUnpublished(row.outboxId())) {
      return Optional.empty();
    }
    Optional<JobView> found = findCurrentJob(row.jobId());
    if (found.isEmpty()) {
      LOG.info(
          "Skipping outbox row {} because job {} no longer exists", row.outboxId(), row.jobId());
      markPublished(row.outboxId());
      return Optional.empty();
    }
    JobView job = found.get();
    if (job.status() != JobStatus.QUEUED || row.attempt() != job.attempt() + 1) {
      LOG.info(
          "Skipping stale outbox row {} for job {} (rowAttempt={}, jobStatus={}, jobAttempt={})",
          row.outboxId(),
          row.jobId(),
          row.attempt(),
          job.status(),
          job.attempt());
      markPublished(row.outboxId());
      return Optional.empty();
    }
    return Optional.of(job);
  }

  private void failJobAndMarkPublished(UUID outboxId, UUID jobId, String errorCode) {
    tx.executeWithoutResult(
        status -> {
          jobService.fail(jobId, errorCode);
          markPublished(outboxId);
        });
  }

  private List<OutboxRow> claimUnpublishedBatch() {
    MapSqlParameterSource params = new MapSqlParameterSource("limit", BATCH_SIZE);
    return jdbc.query(
        "SELECT outbox_id, job_id, attempt, delay_seconds"
            + " FROM job_outbox"
            + " WHERE published_at IS NULL"
            + " ORDER BY created_at ASC, outbox_id ASC"
            + " LIMIT :limit"
            + " FOR UPDATE SKIP LOCKED",
        params,
        (rs, rowNum) ->
            new OutboxRow(
                rs.getObject("outbox_id", UUID.class),
                rs.getObject("job_id", UUID.class),
                rs.getInt("attempt"),
                rs.getInt("delay_seconds")));
  }

  private boolean isUnpublished(UUID outboxId) {
    Boolean unpublished =
        jdbc.queryForObject(
            "SELECT EXISTS ("
                + " SELECT 1 FROM job_outbox"
                + " WHERE outbox_id = :outboxId AND published_at IS NULL"
                + ")",
            new MapSqlParameterSource("outboxId", outboxId),
            Boolean.class);
    return Boolean.TRUE.equals(unpublished);
  }

  private Optional<JobView> findCurrentJob(UUID jobId) {
    List<JobView> found =
        jdbc.query(
            "SELECT job_id, job_type, version_id, status, attempt, requested_by, requested_at,"
                + " started_at, finished_at, result_ref, error_code, worker_version"
                + " FROM processing_job"
                + " WHERE job_id = :jobId",
            new MapSqlParameterSource("jobId", jobId),
            OutboxRelay::mapJobView);
    return found.isEmpty() ? Optional.empty() : Optional.of(found.get(0));
  }

  private void markPublished(UUID outboxId) {
    MapSqlParameterSource params =
        new MapSqlParameterSource()
            .addValue("outboxId", outboxId)
            .addValue("publishedAt", OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC));
    jdbc.update(
        "UPDATE job_outbox SET published_at = :publishedAt"
            + " WHERE outbox_id = :outboxId AND published_at IS NULL",
        params);
  }

  private static JobView mapJobView(ResultSet rs, int rowNum) throws SQLException {
    return new JobView(
        rs.getObject("job_id", UUID.class),
        JobType.valueOf(rs.getString("job_type")),
        rs.getObject("version_id", UUID.class),
        JobStatus.valueOf(rs.getString("status")),
        rs.getInt("attempt"),
        rs.getObject("requested_by", UUID.class),
        toInstant(rs, "requested_at"),
        toInstant(rs, "started_at"),
        toInstant(rs, "finished_at"),
        rs.getString("result_ref"),
        rs.getString("error_code"),
        rs.getString("worker_version"));
  }

  private static Instant toInstant(ResultSet rs, String column) throws SQLException {
    OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
    return value == null ? null : value.toInstant();
  }

  private record OutboxRow(UUID outboxId, UUID jobId, int attempt, int delaySeconds) {}

  private enum RowOutcome {
    SENT,
    SKIPPED,
    FAILED_PERMANENT,
    TRANSIENT_FAILURE
  }
}
