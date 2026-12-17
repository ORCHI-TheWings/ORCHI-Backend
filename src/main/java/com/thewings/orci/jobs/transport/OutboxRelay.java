package com.thewings.orci.jobs.transport;

import com.thewings.orci.common.storage.StorageException;
import com.thewings.orci.jobs.JobService;
import com.thewings.orci.jobs.JobStatus;
import com.thewings.orci.jobs.JobType;
import com.thewings.orci.jobs.JobView;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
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
 * <p><strong>Single-instance assumption:</strong> This relay assumes a single active backend
 * instance (matching the single-container MVP deployment). Row locks from {@code FOR UPDATE SKIP
 * LOCKED} are released before external SQS I/O so database connections and locks are never held
 * across network calls. Running multiple backend instances concurrently may double-publish the same
 * outbox row; Standard SQS duplicate deliveries remain safe because {@link
 * JobService#onEvent(com.thewings.orci.jobs.JobEvent)} deduplicates state transitions by {@code
 * (status, attempt)}. Per-row preparation backoff state is also kept in memory on the single
 * instance.
 *
 * <p>Failure handling distinguishes three classes:
 *
 * <ul>
 *   <li>Permanent input-construction errors ({@link JobInputException}): transition the job to
 *       {@code FAILED} with the specification section 5.3 error code, mark the outbox row handled,
 *       and continue the batch.
 *   <li>Per-row transient preparation errors (such as {@link StorageException} when heading source
 *       objects): skip that row with capped exponential in-memory backoff, exclude backing-off rows
 *       from subsequent SQL claims so they cannot starve healthy jobs, and after {@code
 *       maxPrepareFailures} consecutive failures end the job {@code FAILED} ({@code storage_error}
 *       for storage errors, {@code invalid_request} otherwise) and mark the outbox row handled.
 *   <li>Queue send failures ({@link QueueException} or SQS client errors): leave the row
 *       unpublished and stop the current batch immediately.
 * </ul>
 */
public class OutboxRelay {

  private static final Logger LOG = LoggerFactory.getLogger(OutboxRelay.class);

  /** Maximum number of outbox rows claimed per {@link #relayOnce()} invocation. */
  public static final int BATCH_SIZE = 50;

  /** Default consecutive preparation failures before failing a job permanently. */
  public static final int DEFAULT_MAX_PREPARE_FAILURES = 5;

  /** Default initial backoff after the first transient preparation failure. */
  public static final Duration DEFAULT_BACKOFF_INITIAL = Duration.ofSeconds(2);

  /** Default upper cap for exponential per-row preparation backoff. */
  public static final Duration DEFAULT_BACKOFF_MAX = Duration.ofMinutes(1);

  /** Spec §5.3 error code recorded when storage preparation errors exhaust the failure limit. */
  public static final String STORAGE_ERROR_CODE = "storage_error";

  private static final int MAX_EXPONENT_SHIFT = 30;

  private final NamedParameterJdbcTemplate jdbc;
  private final TransactionTemplate tx;
  private final JobRequestFactory requestFactory;
  private final JobQueue jobQueue;
  private final JobService jobService;
  private final Clock clock;
  private final int maxPrepareFailures;
  private final Duration initialBackoff;
  private final Duration maxBackoff;
  private final ConcurrentHashMap<UUID, BackoffState> prepareBackoffs = new ConcurrentHashMap<>();

  /**
   * Creates a relay using default preparation failure limit ({@value
   * #DEFAULT_MAX_PREPARE_FAILURES}) and backoff bounds ({@code 2s..1m}).
   */
  public OutboxRelay(
      NamedParameterJdbcTemplate jdbc,
      PlatformTransactionManager transactionManager,
      JobRequestFactory requestFactory,
      JobQueue jobQueue,
      JobService jobService,
      Clock clock) {
    this(
        jdbc,
        transactionManager,
        requestFactory,
        jobQueue,
        jobService,
        clock,
        DEFAULT_MAX_PREPARE_FAILURES,
        DEFAULT_BACKOFF_INITIAL,
        DEFAULT_BACKOFF_MAX);
  }

  /**
   * Creates a relay with explicit per-row preparation retry limit and exponential backoff bounds.
   */
  public OutboxRelay(
      NamedParameterJdbcTemplate jdbc,
      PlatformTransactionManager transactionManager,
      JobRequestFactory requestFactory,
      JobQueue jobQueue,
      JobService jobService,
      Clock clock,
      int maxPrepareFailures,
      Duration initialBackoff,
      Duration maxBackoff) {
    this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    this.tx =
        new TransactionTemplate(Objects.requireNonNull(transactionManager, "transactionManager"));
    this.requestFactory = Objects.requireNonNull(requestFactory, "requestFactory");
    this.jobQueue = Objects.requireNonNull(jobQueue, "jobQueue");
    this.jobService = Objects.requireNonNull(jobService, "jobService");
    this.clock = Objects.requireNonNull(clock, "clock");
    if (maxPrepareFailures < 1) {
      throw new IllegalArgumentException("maxPrepareFailures must be >= 1");
    }
    this.maxPrepareFailures = maxPrepareFailures;
    this.initialBackoff = Objects.requireNonNull(initialBackoff, "initialBackoff");
    this.maxBackoff = Objects.requireNonNull(maxBackoff, "maxBackoff");
    if (initialBackoff.isZero() || initialBackoff.isNegative()) {
      throw new IllegalArgumentException("initialBackoff must be positive");
    }
    if (maxBackoff.compareTo(initialBackoff) < 0) {
      throw new IllegalArgumentException("maxBackoff must be >= initialBackoff");
    }
  }

  /**
   * Claims up to {@value #BATCH_SIZE} ready unpublished outbox rows (excluding rows currently in
   * preparation backoff) in a short transaction, then relays each row without holding database
   * locks across external I/O.
   *
   * @return number of messages actually sent to the queue
   */
  public int relayOnce() {
    Instant now = clock.instant();
    List<UUID> backingOffIds = backingOffOutboxIds(now);
    List<OutboxRow> batch = tx.execute(status -> claimUnpublishedBatch(backingOffIds));
    if (batch == null || batch.isEmpty()) {
      return 0;
    }

    int published = 0;
    for (OutboxRow row : batch) {
      RowOutcome outcome = processRow(row);
      if (outcome == RowOutcome.SENT) {
        published++;
      } else if (outcome == RowOutcome.SEND_FAILURE) {
        break;
      }
    }
    return published;
  }

  private RowOutcome processRow(OutboxRow row) {
    Optional<JobView> currentJob = tx.execute(status -> checkCurrentOrMarkStale(row));
    if (currentJob == null || currentJob.isEmpty()) {
      prepareBackoffs.remove(row.outboxId());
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
      prepareBackoffs.remove(row.outboxId());
      return RowOutcome.FAILED_PERMANENT;
    } catch (RuntimeException exception) {
      return handlePrepareFailure(row, exception);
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
      return RowOutcome.SEND_FAILURE;
    }

    tx.executeWithoutResult(status -> markPublished(row.outboxId()));
    prepareBackoffs.remove(row.outboxId());
    return RowOutcome.SENT;
  }

  private RowOutcome handlePrepareFailure(OutboxRow row, RuntimeException exception) {
    BackoffState previous = prepareBackoffs.get(row.outboxId());
    int failures = (previous == null ? 0 : previous.failures()) + 1;

    if (failures >= maxPrepareFailures) {
      String errorCode = resolvePrepareExhaustedErrorCode(exception);
      LOG.error(
          "Exhausted {}/{} preparation failures for outbox row {} (job {}); failing job with {}",
          failures,
          maxPrepareFailures,
          row.outboxId(),
          row.jobId(),
          errorCode,
          exception);
      failJobAndMarkPublished(row.outboxId(), row.jobId(), errorCode);
      prepareBackoffs.remove(row.outboxId());
      return RowOutcome.FAILED_PERMANENT;
    }

    Duration delay = computeBackoff(failures);
    Instant nextAttemptAt = clock.instant().plus(delay);
    prepareBackoffs.put(row.outboxId(), new BackoffState(failures, nextAttemptAt));
    LOG.warn(
        "Transient error preparing outbox row {} for job {} attempt {} ({}/{} failures);"
            + " skipping row and backing off for {}",
        row.outboxId(),
        row.jobId(),
        row.attempt(),
        failures,
        maxPrepareFailures,
        delay,
        exception);
    return RowOutcome.PREPARE_BACKOFF;
  }

  private List<UUID> backingOffOutboxIds(Instant now) {
    return prepareBackoffs.entrySet().stream()
        .filter(entry -> entry.getValue().nextAttemptAt().isAfter(now))
        .map(Map.Entry::getKey)
        .toList();
  }

  private Duration computeBackoff(int failures) {
    int shift = Math.min(Math.max(0, failures - 1), MAX_EXPONENT_SHIFT);
    long multiplier = 1L << shift;
    long initialMillis = Math.max(1L, initialBackoff.toMillis());
    long maxMillis = Math.max(initialMillis, maxBackoff.toMillis());
    long delayMillis =
        initialMillis > maxMillis / multiplier
            ? maxMillis
            : Math.min(maxMillis, initialMillis * multiplier);
    return Duration.ofMillis(delayMillis);
  }

  private static String resolvePrepareExhaustedErrorCode(Throwable throwable) {
    Throwable current = throwable;
    while (current != null) {
      if (current instanceof StorageException) {
        return STORAGE_ERROR_CODE;
      }
      current = current.getCause();
    }
    return JobInputException.INVALID_REQUEST;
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

  private List<OutboxRow> claimUnpublishedBatch(List<UUID> backingOffIds) {
    MapSqlParameterSource params = new MapSqlParameterSource("limit", BATCH_SIZE);
    StringBuilder sql =
        new StringBuilder(
            "SELECT outbox_id, job_id, attempt, delay_seconds"
                + " FROM job_outbox"
                + " WHERE published_at IS NULL");
    if (!backingOffIds.isEmpty()) {
      sql.append(" AND outbox_id NOT IN (:backingOffIds)");
      params.addValue("backingOffIds", backingOffIds);
    }
    sql.append(" ORDER BY created_at ASC, outbox_id ASC LIMIT :limit FOR UPDATE SKIP LOCKED");
    return jdbc.query(
        sql.toString(),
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

  private record BackoffState(int failures, Instant nextAttemptAt) {}

  private enum RowOutcome {
    SENT,
    SKIPPED,
    FAILED_PERMANENT,
    PREPARE_BACKOFF,
    SEND_FAILURE
  }
}
