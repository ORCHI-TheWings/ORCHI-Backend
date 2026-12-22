package com.thewings.orchi.account.retention;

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
 * Purges {@code refresh_token} rows whose {@code revoked_at} or {@code expires_at} is at or before
 * the retention {@code cutoff} ({@code revoked_at <= :cutoff OR expires_at <= :cutoff}).
 *
 * <p>Tokens revoked or expired more recently than {@code cutoff} are retained until their timestamp
 * passes the retention period. {@code users} rows are never deleted so author and publisher foreign
 * keys remain intact.
 */
@Component
public class AccountPurgeStep implements PurgeStep {

  /** Execution order of the account retention step. */
  public static final int ORDER = 600;

  private final NamedParameterJdbcTemplate jdbc;
  private final TransactionTemplate writeTx;

  /** Creates the account retention step. */
  public AccountPurgeStep(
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
                "DELETE FROM refresh_token"
                    + " WHERE revoked_at <= :cutoff"
                    + "    OR expires_at <= :cutoff",
                params));
  }
}
