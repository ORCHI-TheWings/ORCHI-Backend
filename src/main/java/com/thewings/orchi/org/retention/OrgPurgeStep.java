package com.thewings.orchi.org.retention;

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
 * Applies the two-layer retention rules to organisation tables (entities.md §2.1):
 *
 * <ol>
 *   <li>Layer 1 (content): deletes {@code announcement} rows belonging to expired {@code DISCARDED}
 *       groups, and deletes {@code WITHDRAWN} {@code membership} rows whose {@code
 *       status_changed_at <= cutoff}.
 *   <li>Layer 2 (structure): deletes expired {@code DISCARDED} {@code part_group} rows bottom-up
 *       once no retained {@code score}, {@code announcement}, {@code membership} or descendant
 *       {@code part_group} references them.
 * </ol>
 */
@Component
public class OrgPurgeStep implements PurgeStep {

  /** Execution order of the organisation retention step (runs after score). */
  public static final int ORDER = 500;

  private final NamedParameterJdbcTemplate jdbc;
  private final TransactionTemplate writeTx;

  /** Creates the organisation retention step. */
  public OrgPurgeStep(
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
        status -> {
          // Layer 1: announcements of expired discarded groups.
          jdbc.update(
              "DELETE FROM announcement a"
                  + " USING part_group pg"
                  + " WHERE a.group_id = pg.group_id"
                  + "   AND pg.group_status = 'DISCARDED'"
                  + "   AND pg.status_changed_at <= :cutoff",
              params);

          // Layer 1: withdrawn memberships past the retention cutoff.
          jdbc.update(
              "DELETE FROM membership m"
                  + " WHERE m.membership_status = 'WITHDRAWN'"
                  + "   AND m.status_changed_at <= :cutoff",
              params);

          // Layer 2: discarded part groups with no retained scores, memberships, announcements or
          // other groups pointing to them (deleted bottom-up for multi-level trees).
          int deleted;
          do {
            deleted =
                jdbc.update(
                    "DELETE FROM part_group pg"
                        + " WHERE pg.group_status = 'DISCARDED'"
                        + "   AND pg.status_changed_at <= :cutoff"
                        + "   AND NOT EXISTS ("
                        + "       SELECT 1 FROM score s WHERE s.group_id = pg.group_id"
                        + "   )"
                        + "   AND NOT EXISTS ("
                        + "       SELECT 1 FROM announcement a WHERE a.group_id = pg.group_id"
                        + "   )"
                        + "   AND NOT EXISTS ("
                        + "       SELECT 1 FROM membership m"
                        + "       WHERE m.group_id = pg.group_id OR m.root_group_id = pg.group_id"
                        + "   )"
                        + "   AND NOT EXISTS ("
                        + "       SELECT 1 FROM part_group other"
                        + "       WHERE other.parent_group_id = pg.group_id"
                        + "          OR (other.root_group_id = pg.group_id"
                        + "              AND other.group_id <> pg.group_id)"
                        + "   )",
                    params);
          } while (deleted > 0);
        });
  }
}
