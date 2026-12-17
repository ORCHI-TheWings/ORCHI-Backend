package com.thewings.orci.jobs.transport;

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
 * Polls unpublished {@code job_outbox} rows with {@code FOR UPDATE SKIP LOCKED}, re-verifies that
 * each target job is still {@code QUEUED} on the matching attempt, publishes {@code JobRequest}
 * messages to the routed queue, and stamps {@code published_at} (Contracts C8).
 */
public class OutboxRelay {

  private static final Logger LOG = LoggerFactory.getLogger(OutboxRelay.class);

  /** Maximum number of outbox rows claimed per {@link #relayOnce()} invocation. */
  public static final int BATCH_SIZE = 50;

  private final NamedParameterJdbcTemplate jdbc;
  private final TransactionTemplate tx;
  private final JobRequestFactory requestFactory;
  private final JobQueue jobQueue;
  private final Clock clock;

  /** Creates a relay wired with JDBC, transaction management, request factory and queue port. */
  public OutboxRelay(
      NamedParameterJdbcTemplate jdbc,
      PlatformTransactionManager transactionManager,
      JobRequestFactory requestFactory,
      JobQueue jobQueue,
      Clock clock) {
    this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    this.tx =
        new TransactionTemplate(Objects.requireNonNull(transactionManager, "transactionManager"));
    this.requestFactory = Objects.requireNonNull(requestFactory, "requestFactory");
    this.jobQueue = Objects.requireNonNull(jobQueue, "jobQueue");
    this.clock = Objects.requireNonNull(clock, "clock");
  }

  /**
   * Claims up to {@value #BATCH_SIZE} unpublished outbox rows and relays each still-current {@code
   * QUEUED} job to its routed queue.
   *
   * <p>Stale outbox rows (where the job is no longer {@code QUEUED} or the row's {@code attempt} is
   * no longer {@code job.attempt + 1}) are marked published without sending to the queue. Rows
   * whose publication fails remain unpublished for the next cycle without propagating an exception.
   *
   * @return number of messages actually sent to the queue
   */
  public int relayOnce() {
    Integer count =
        tx.execute(
            status -> {
              List<OutboxRow> rows = claimUnpublishedBatch();
              int published = 0;
              for (OutboxRow row : rows) {
                if (relayRow(row)) {
                  published++;
                }
              }
              return published;
            });
    return count == null ? 0 : count;
  }

  private boolean relayRow(OutboxRow row) {
    Optional<JobView> found = findCurrentJob(row.jobId());
    if (found.isEmpty()) {
      LOG.info(
          "Skipping outbox row {} because job {} no longer exists", row.outboxId(), row.jobId());
      markPublished(row.outboxId());
      return false;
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
      return false;
    }

    try {
      String body = requestFactory.create(job, row.attempt());
      QueueRole targetQueue = requestFactory.targetQueue(job.type());
      jobQueue.send(targetQueue, body, row.delaySeconds());
    } catch (RuntimeException exception) {
      LOG.warn(
          "Failed to publish outbox row {} for job {} attempt {}; leaving unpublished for retry",
          row.outboxId(),
          row.jobId(),
          row.attempt(),
          exception);
      return false;
    }

    markPublished(row.outboxId());
    return true;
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
        "UPDATE job_outbox SET published_at = :publishedAt WHERE outbox_id = :outboxId", params);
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
}
