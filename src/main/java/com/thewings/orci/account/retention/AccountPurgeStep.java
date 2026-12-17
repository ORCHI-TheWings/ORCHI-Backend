package com.thewings.orci.account.retention;

import com.thewings.orci.common.retention.PurgeStep;
import java.time.Clock;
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
 * Purges revoked and expired {@code refresh_token} rows.
 *
 * <p>{@code users} rows are never deleted so author and publisher foreign keys remain intact.
 */
@Component
public class AccountPurgeStep implements PurgeStep {

  /** Execution order of the account retention step. */
  public static final int ORDER = 600;

  private final NamedParameterJdbcTemplate jdbc;
  private final Clock clock;
  private final TransactionTemplate writeTx;

  /** Creates the account retention step. */
  public AccountPurgeStep(
      NamedParameterJdbcTemplate jdbc, Clock clock, PlatformTransactionManager transactionManager) {
    this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    this.clock = Objects.requireNonNull(clock, "clock");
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
    Instant now = clock.instant();
    Instant expiryReference = cutoff.isAfter(now) ? cutoff : now;
    MapSqlParameterSource params =
        new MapSqlParameterSource("now", OffsetDateTime.ofInstant(expiryReference, ZoneOffset.UTC));
    writeTx.executeWithoutResult(
        status ->
            jdbc.update(
                "DELETE FROM refresh_token"
                    + " WHERE revoked_at IS NOT NULL"
                    + "    OR expires_at <= :now",
                params));
  }
}
