package com.thewings.orchi.jobs;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * JDBC repository for the {@code job_outbox} table.
 *
 * <p>Kept outside JPA so the domain entity metamodel stays limited to the 19 specification entities
 * while still participating in the surrounding Spring transaction.
 */
@Repository
public class JobOutboxRepository {

  private final NamedParameterJdbcTemplate jdbc;

  /** Creates an outbox repository backed by {@code jdbc}. */
  public JobOutboxRepository(NamedParameterJdbcTemplate jdbc) {
    this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
  }

  /** Inserts an unpublished outbox row in the current transaction. */
  public void insert(UUID outboxId, UUID jobId, int attempt, int delaySeconds, Instant createdAt) {
    Objects.requireNonNull(outboxId, "outboxId");
    Objects.requireNonNull(jobId, "jobId");
    Objects.requireNonNull(createdAt, "createdAt");
    MapSqlParameterSource params =
        new MapSqlParameterSource()
            .addValue("outboxId", outboxId)
            .addValue("jobId", jobId)
            .addValue("attempt", attempt)
            .addValue("delaySeconds", delaySeconds)
            .addValue("createdAt", OffsetDateTime.ofInstant(createdAt, ZoneOffset.UTC));
    jdbc.update(
        "INSERT INTO job_outbox (outbox_id, job_id, attempt, delay_seconds, created_at)"
            + " VALUES (:outboxId, :jobId, :attempt, :delaySeconds, :createdAt)",
        params);
  }

  /**
   * Returns IDs of {@code QUEUED} jobs in {@code jobTypes} that have no unpublished outbox row and
   * either had their most recent outbox row published at or before {@code publishedBefore}, or have
   * no outbox row at all and were requested at or before {@code publishedBefore}.
   */
  public List<UUID> findQueuedJobIdsWithStaleOutbox(
      Set<JobType> jobTypes, Instant publishedBefore) {
    Objects.requireNonNull(jobTypes, "jobTypes");
    Objects.requireNonNull(publishedBefore, "publishedBefore");
    if (jobTypes.isEmpty()) {
      return List.of();
    }
    List<String> typeNames = jobTypes.stream().map(JobType::name).toList();
    MapSqlParameterSource params =
        new MapSqlParameterSource()
            .addValue("jobTypes", typeNames)
            .addValue("publishedBefore", OffsetDateTime.ofInstant(publishedBefore, ZoneOffset.UTC));
    return jdbc.query(
        "SELECT j.job_id"
            + " FROM processing_job j"
            + " LEFT JOIN LATERAL ("
            + "     SELECT o.outbox_id, o.published_at"
            + "     FROM job_outbox o"
            + "     WHERE o.job_id = j.job_id"
            + "     ORDER BY o.created_at DESC, o.outbox_id DESC"
            + "     LIMIT 1"
            + " ) latest ON true"
            + " WHERE j.status = 'QUEUED'"
            + "   AND j.job_type IN (:jobTypes)"
            + "   AND NOT EXISTS ("
            + "       SELECT 1 FROM job_outbox u"
            + "       WHERE u.job_id = j.job_id AND u.published_at IS NULL"
            + "   )"
            + "   AND ("
            + "       (latest.outbox_id IS NOT NULL"
            + "           AND latest.published_at IS NOT NULL"
            + "           AND latest.published_at <= :publishedBefore)"
            + "       OR (latest.outbox_id IS NULL AND j.requested_at <= :publishedBefore)"
            + "   )"
            + " ORDER BY j.job_id ASC",
        params,
        (rs, rowNum) -> rs.getObject("job_id", UUID.class));
  }

  /**
   * Re-checks under lock whether {@code jobId} has no unpublished outbox row and either its most
   * recent outbox row was published at or before {@code publishedBefore}, or it has no outbox row
   * at all and was requested at or before {@code publishedBefore}.
   */
  public boolean isEligibleForRedispatch(UUID jobId, Instant publishedBefore) {
    Objects.requireNonNull(jobId, "jobId");
    Objects.requireNonNull(publishedBefore, "publishedBefore");
    MapSqlParameterSource params =
        new MapSqlParameterSource()
            .addValue("jobId", jobId)
            .addValue("publishedBefore", OffsetDateTime.ofInstant(publishedBefore, ZoneOffset.UTC));
    Boolean eligible =
        jdbc.queryForObject(
            "SELECT EXISTS ("
                + " SELECT 1"
                + " FROM processing_job j"
                + " LEFT JOIN LATERAL ("
                + "     SELECT o.outbox_id, o.published_at"
                + "     FROM job_outbox o"
                + "     WHERE o.job_id = j.job_id"
                + "     ORDER BY o.created_at DESC, o.outbox_id DESC"
                + "     LIMIT 1"
                + " ) latest ON true"
                + " WHERE j.job_id = :jobId"
                + "   AND NOT EXISTS ("
                + "       SELECT 1 FROM job_outbox u"
                + "       WHERE u.job_id = j.job_id AND u.published_at IS NULL"
                + "   )"
                + "   AND ("
                + "       (latest.outbox_id IS NOT NULL"
                + "           AND latest.published_at IS NOT NULL"
                + "           AND latest.published_at <= :publishedBefore)"
                + "       OR (latest.outbox_id IS NULL AND j.requested_at <= :publishedBefore)"
                + "   )"
                + ")",
            params,
            Boolean.class);
    return Boolean.TRUE.equals(eligible);
  }
}
