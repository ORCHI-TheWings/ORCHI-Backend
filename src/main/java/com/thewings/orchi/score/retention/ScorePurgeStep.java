package com.thewings.orchi.score.retention;

import com.thewings.orchi.common.retention.PurgeStep;
import com.thewings.orchi.common.storage.ObjectStore;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Applies the two-layer retention rules to score tables (entities.md §2.1, E-13):
 *
 * <ol>
 *   <li>Layer 1 (content): deletes {@code score_file} rows for every expired ({@code DISCARDED} or
 *       {@code SUPERSEDED} at or before {@code cutoff}) version; deletes a stored original object
 *       only after no remaining {@code score_file} row references its {@code file_uri}.
 *   <li>Layer 2 (structure): clears {@code base_version_id} pointing to versions being purged,
 *       deletes unreferenced expired {@code score_version} rows, and deletes {@code score_part} and
 *       {@code score} rows for scores owned by expired {@code DISCARDED} groups once no version of
 *       the score remains.
 * </ol>
 */
@Component
public class ScorePurgeStep implements PurgeStep {

  /** Execution order of the score retention step (runs after notation and jobs, before org). */
  public static final int ORDER = 400;

  private static final Logger LOG = LoggerFactory.getLogger(ScorePurgeStep.class);
  private static final int BATCH_SIZE = 500;

  private final NamedParameterJdbcTemplate jdbc;
  private final ObjectStore objectStore;
  private final TransactionTemplate writeTx;

  /** Creates the score retention step. */
  public ScorePurgeStep(
      NamedParameterJdbcTemplate jdbc,
      ObjectStore objectStore,
      PlatformTransactionManager transactionManager) {
    this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    this.objectStore = Objects.requireNonNull(objectStore, "objectStore");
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
          // Layer 1: delete ScoreFile rows for all expired versions and track their file URIs.
          List<String> deletedUris =
              jdbc.queryForList(
                  "DELETE FROM score_file sf"
                      + " USING score_version sv"
                      + " WHERE sf.version_id = sv.version_id"
                      + "   AND sv.version_status IN ('DISCARDED', 'SUPERSEDED')"
                      + "   AND sv.status_changed_at <= :cutoff"
                      + " RETURNING sf.file_uri",
                  params,
                  String.class);

          final List<String> orphanedFileUris = findUnreferencedFileUris(deletedUris);

          // Layer 2: null out base_version_id references to versions that are eligible for
          // deletion (skipping any version that still has child rows, e.g. if a session was
          // deleted between earlier steps or an earlier step failed).
          jdbc.update(
              "UPDATE score_version target"
                  + " SET base_version_id = NULL"
                  + " WHERE target.base_version_id IN ("
                  + "     SELECT sv.version_id"
                  + "     FROM score_version sv"
                  + "     WHERE sv.version_status IN ('DISCARDED', 'SUPERSEDED')"
                  + "       AND sv.status_changed_at <= :cutoff"
                  + "       AND NOT EXISTS ("
                  + "           SELECT 1 FROM practice_session ps"
                  + "           WHERE ps.version_id = sv.version_id"
                  + "       )"
                  + "       AND NOT EXISTS ("
                  + "           SELECT 1 FROM measure m WHERE m.version_id = sv.version_id"
                  + "       )"
                  + "       AND NOT EXISTS ("
                  + "           SELECT 1 FROM processing_job pj WHERE pj.version_id = sv.version_id"
                  + "       )"
                  + "       AND NOT EXISTS ("
                  + "           SELECT 1 FROM annotation a WHERE a.version_id = sv.version_id"
                  + "       )"
                  + "       AND NOT EXISTS ("
                  + "           SELECT 1 FROM accompaniment_part ap"
                  + "           WHERE ap.version_id = sv.version_id"
                  + "       )"
                  + " )",
              params);

          // Layer 2: delete unreferenced expired ScoreVersion rows that have no remaining child
          // rows.
          List<UUID> deletedVersionIds =
              jdbc.queryForList(
                  "DELETE FROM score_version sv"
                      + " WHERE sv.version_status IN ('DISCARDED', 'SUPERSEDED')"
                      + "   AND sv.status_changed_at <= :cutoff"
                      + "   AND NOT EXISTS ("
                      + "       SELECT 1 FROM practice_session ps"
                      + "       WHERE ps.version_id = sv.version_id"
                      + "   )"
                      + "   AND NOT EXISTS ("
                      + "       SELECT 1 FROM measure m WHERE m.version_id = sv.version_id"
                      + "   )"
                      + "   AND NOT EXISTS ("
                      + "       SELECT 1 FROM processing_job pj WHERE pj.version_id = sv.version_id"
                      + "   )"
                      + "   AND NOT EXISTS ("
                      + "       SELECT 1 FROM annotation a WHERE a.version_id = sv.version_id"
                      + "   )"
                      + "   AND NOT EXISTS ("
                      + "       SELECT 1 FROM accompaniment_part ap"
                      + "       WHERE ap.version_id = sv.version_id"
                      + "   )"
                      + " RETURNING sv.version_id",
                  params,
                  UUID.class);

          // Layer 2: delete ScorePart rows for scores of expired discarded groups with no retained
          // versions (and no practice session referencing any part of the score).
          jdbc.update(
              "DELETE FROM score_part sp"
                  + " USING score s, part_group pg"
                  + " WHERE sp.score_id = s.score_id"
                  + "   AND s.group_id = pg.group_id"
                  + "   AND pg.group_status = 'DISCARDED'"
                  + "   AND pg.status_changed_at <= :cutoff"
                  + "   AND NOT EXISTS ("
                  + "       SELECT 1 FROM score_version sv WHERE sv.score_id = s.score_id"
                  + "   )"
                  + "   AND NOT EXISTS ("
                  + "       SELECT 1 FROM practice_session ps"
                  + "       JOIN score_part sp2 ON ps.score_part_id = sp2.score_part_id"
                  + "       WHERE sp2.score_id = s.score_id"
                  + "   )",
              params);

          // Layer 2: delete Score rows of expired discarded groups with no retained versions/parts.
          jdbc.update(
              "DELETE FROM score s"
                  + " USING part_group pg"
                  + " WHERE s.group_id = pg.group_id"
                  + "   AND pg.group_status = 'DISCARDED'"
                  + "   AND pg.status_changed_at <= :cutoff"
                  + "   AND NOT EXISTS ("
                  + "       SELECT 1 FROM score_version sv WHERE sv.score_id = s.score_id"
                  + "   )"
                  + "   AND NOT EXISTS ("
                  + "       SELECT 1 FROM score_part sp WHERE sp.score_id = s.score_id"
                  + "   )",
              params);

          List<String> uploadPrefixes =
              deletedVersionIds.stream().map(id -> "uploads/" + id + "/").toList();
          scheduleStorageCleanupAfterCommit(orphanedFileUris, uploadPrefixes);
        });
  }

  private List<String> findUnreferencedFileUris(List<String> deletedUris) {
    Set<String> candidates = new LinkedHashSet<>();
    for (String uri : deletedUris) {
      if (uri != null && !uri.isBlank()) {
        candidates.add(uri);
      }
    }
    if (candidates.isEmpty()) {
      return List.of();
    }
    List<String> list = new ArrayList<>(candidates);
    for (int start = 0; start < list.size(); start += BATCH_SIZE) {
      List<String> batch = list.subList(start, Math.min(start + BATCH_SIZE, list.size()));
      List<String> stillReferenced =
          jdbc.queryForList(
              "SELECT DISTINCT file_uri FROM score_file WHERE file_uri IN (:uris)",
              new MapSqlParameterSource("uris", batch),
              String.class);
      candidates.removeAll(stillReferenced);
    }
    return List.copyOf(candidates);
  }

  private void scheduleStorageCleanupAfterCommit(
      List<String> orphanedFileUris, List<String> uploadPrefixes) {
    if (orphanedFileUris.isEmpty() && uploadPrefixes.isEmpty()) {
      return;
    }
    if (TransactionSynchronizationManager.isSynchronizationActive()) {
      TransactionSynchronizationManager.registerSynchronization(
          new TransactionSynchronization() {
            @Override
            public void afterCommit() {
              deleteStorageBestEffort(orphanedFileUris, uploadPrefixes);
            }
          });
    } else {
      deleteStorageBestEffort(orphanedFileUris, uploadPrefixes);
    }
  }

  private void deleteStorageBestEffort(List<String> orphanedFileUris, List<String> uploadPrefixes) {
    if (!orphanedFileUris.isEmpty()) {
      try {
        objectStore.deleteAll(orphanedFileUris);
      } catch (RuntimeException exception) {
        LOG.warn(
            "Failed to delete {} unreferenced score file objects",
            orphanedFileUris.size(),
            exception);
      }
    }
    for (String prefix : uploadPrefixes) {
      try {
        objectStore.deletePrefix(prefix);
      } catch (RuntimeException exception) {
        LOG.warn("Failed to delete leftover upload prefix {}", prefix, exception);
      }
    }
  }
}
