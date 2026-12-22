package com.thewings.orchi.notation.retention;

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
 * Applies the two-layer retention rules to notation tables.
 *
 * <ol>
 *   <li>Layer 1 (content): deletes {@code annotation} and {@code accompaniment_part} rows (and
 *       unreferenced accompaniment playback objects) for every {@code DISCARDED} or {@code
 *       SUPERSEDED} version whose {@code status_changed_at <= cutoff}.
 *   <li>Layer 2 (structure): deletes {@code music_element} and {@code measure} rows for expired
 *       versions that are not referenced by any {@code practice_session}.
 * </ol>
 */
@Component
public class NotationPurgeStep implements PurgeStep {

  /** Execution order of the notation retention step (runs after practice and before score). */
  public static final int ORDER = 200;

  private static final Logger LOG = LoggerFactory.getLogger(NotationPurgeStep.class);
  private static final int BATCH_SIZE = 500;

  private final NamedParameterJdbcTemplate jdbc;
  private final ObjectStore objectStore;
  private final TransactionTemplate writeTx;

  /** Creates the notation retention step. */
  public NotationPurgeStep(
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
          // Layer 1: annotations of all expired versions (referenced or not).
          jdbc.update(
              "DELETE FROM annotation a"
                  + " USING score_version sv"
                  + " WHERE a.version_id = sv.version_id"
                  + "   AND sv.version_status IN ('DISCARDED', 'SUPERSEDED')"
                  + "   AND sv.status_changed_at <= :cutoff",
              params);

          // Layer 1: accompaniment parts of all expired versions and their playback objects.
          List<String> deletedRefs =
              jdbc.queryForList(
                  "DELETE FROM accompaniment_part ap"
                      + " USING score_version sv"
                      + " WHERE ap.version_id = sv.version_id"
                      + "   AND sv.version_status IN ('DISCARDED', 'SUPERSEDED')"
                      + "   AND sv.status_changed_at <= :cutoff"
                      + " RETURNING ap.playback_data_ref",
                  params,
                  String.class);

          List<String> orphanedRefs = findUnreferencedPlaybackRefs(deletedRefs);

          // Layer 2: music elements and measures only for unreferenced expired versions.
          jdbc.update(
              "DELETE FROM music_element me"
                  + " USING measure m, score_version sv"
                  + " WHERE me.measure_id = m.measure_id"
                  + "   AND m.version_id = sv.version_id"
                  + "   AND sv.version_status IN ('DISCARDED', 'SUPERSEDED')"
                  + "   AND sv.status_changed_at <= :cutoff"
                  + "   AND NOT EXISTS ("
                  + "       SELECT 1 FROM practice_session ps WHERE ps.version_id = sv.version_id"
                  + "   )"
                  + "   AND NOT EXISTS ("
                  + "       SELECT 1 FROM comprehensive_feedback cf"
                  + "       WHERE cf.measure_id = m.measure_id"
                  + "   )",
              params);

          jdbc.update(
              "DELETE FROM measure m"
                  + " USING score_version sv"
                  + " WHERE m.version_id = sv.version_id"
                  + "   AND sv.version_status IN ('DISCARDED', 'SUPERSEDED')"
                  + "   AND sv.status_changed_at <= :cutoff"
                  + "   AND NOT EXISTS ("
                  + "       SELECT 1 FROM practice_session ps WHERE ps.version_id = sv.version_id"
                  + "   )"
                  + "   AND NOT EXISTS ("
                  + "       SELECT 1 FROM music_element me WHERE me.measure_id = m.measure_id"
                  + "   )"
                  + "   AND NOT EXISTS ("
                  + "       SELECT 1 FROM annotation a WHERE a.measure_id = m.measure_id"
                  + "   )"
                  + "   AND NOT EXISTS ("
                  + "       SELECT 1 FROM comprehensive_feedback cf"
                  + "       WHERE cf.measure_id = m.measure_id"
                  + "   )",
              params);

          scheduleObjectDeletesAfterCommit(orphanedRefs);
        });
  }

  private List<String> findUnreferencedPlaybackRefs(List<String> deletedRefs) {
    Set<String> candidates = new LinkedHashSet<>();
    for (String ref : deletedRefs) {
      if (ref != null && !ref.isBlank()) {
        candidates.add(ref);
      }
    }
    if (candidates.isEmpty()) {
      return List.of();
    }
    List<String> candidateList = new ArrayList<>(candidates);
    for (int start = 0; start < candidateList.size(); start += BATCH_SIZE) {
      List<String> batch =
          candidateList.subList(start, Math.min(start + BATCH_SIZE, candidateList.size()));
      List<String> stillReferenced =
          jdbc.queryForList(
              "SELECT DISTINCT playback_data_ref"
                  + " FROM accompaniment_part"
                  + " WHERE playback_data_ref IN (:refs)",
              new MapSqlParameterSource("refs", batch),
              String.class);
      candidates.removeAll(stillReferenced);
    }
    return List.copyOf(candidates);
  }

  private void scheduleObjectDeletesAfterCommit(List<String> keys) {
    if (keys.isEmpty()) {
      return;
    }
    if (TransactionSynchronizationManager.isSynchronizationActive()) {
      TransactionSynchronizationManager.registerSynchronization(
          new TransactionSynchronization() {
            @Override
            public void afterCommit() {
              deleteKeysBestEffort(keys);
            }
          });
    } else {
      deleteKeysBestEffort(keys);
    }
  }

  private void deleteKeysBestEffort(List<String> keys) {
    for (String key : keys) {
      try {
        objectStore.delete(key);
      } catch (RuntimeException exception) {
        LOG.warn("Failed to delete accompaniment playback object {}", key, exception);
      }
    }
  }
}
