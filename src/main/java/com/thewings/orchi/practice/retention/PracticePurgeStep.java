package com.thewings.orchi.practice.retention;

import com.thewings.orchi.common.retention.PurgeStep;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Purges personal practice results ({@code practice_session} and, via {@code ON DELETE CASCADE},
 * its {@code practice_run}, {@code comprehensive_feedback} and {@code practice_report} rows) for
 * accounts withdrawn at or before the retention cutoff.
 *
 * <p>Runs first so versions that were kept solely because a withdrawn user's session referenced
 * them become unreferenced and can be purged in the same retention pass.
 */
@Component
public class PracticePurgeStep implements PurgeStep {

  /** Execution order of the practice retention step (runs before notation, jobs, score and org). */
  public static final int ORDER = 100;

  private final NamedParameterJdbcTemplate jdbc;
  private final TransactionTemplate writeTx;

  /** Creates the practice retention step. */
  public PracticePurgeStep(
      NamedParameterJdbcTemplate jdbc, PlatformTransactionManager transactionManager) {
    this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    this.writeTx =
        new TransactionTemplate(Objects.requireNonNull(transactionManager, "transactionManager"));
  }

  @Override
  public int order() {
    return ORDER;
  }

  @Override
  public void purge(Instant cutoff) {
    Objects.requireNonNull(cutoff, "cutoff");
    MapSqlParameterSource params =
        new MapSqlParameterSource("cutoff", OffsetDateTime.ofInstant(cutoff, ZoneOffset.UTC));
    writeTx.executeWithoutResult(
        status ->
            jdbc.update(
                "DELETE FROM practice_session ps"
                    + " USING users u"
                    + " WHERE ps.user_id = u.user_id"
                    + "   AND u.account_status = 'WITHDRAWN'"
                    + "   AND u.status_changed_at <= :cutoff",
                params));
  }
}
