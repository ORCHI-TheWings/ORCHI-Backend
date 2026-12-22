package com.thewings.orchi.jobs.retention;

import com.thewings.orchi.common.retention.PurgeStep;
import com.thewings.orchi.common.storage.ObjectStore;
import com.thewings.orchi.jobs.JobType;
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
 * Purges {@code processing_job} rows, their {@code job_outbox} rows and stored job artifacts under
 * the two-layer retention rules (Contracts C8, SG16; entities.md §2.1):
 *
 * <ul>
 *   <li>Unreferenced expired versions: deletes {@code job_outbox} rows before deleting {@code
 *       processing_job} rows, and removes S3 artifacts after commit (for {@code RECOGNITION}, the
 *       entire job prefix {@code recognition/{versionId}/{jobId}/} via {@link
 *       ObjectStore#deletePrefix}).
 *   <li>Session-referenced expired versions: keeps {@code processing_job} rows, clears {@code
 *       result_ref} to {@code null} once both the version status change and the job's completion
 *       (or request) passed the cutoff, and removes the corresponding S3 artifacts after commit.
 * </ul>
 */
@Component
public class JobsPurgeStep implements PurgeStep {

  /**
   * Execution order of the jobs retention step (runs before score deletes {@code score_version}).
   */
  public static final int ORDER = 300;

  private static final Logger LOG = LoggerFactory.getLogger(JobsPurgeStep.class);
  private static final int BATCH_SIZE = 500;

  private final NamedParameterJdbcTemplate jdbc;
  private final ObjectStore objectStore;
  private final TransactionTemplate writeTx;

  /** Creates the jobs retention step. */
  public JobsPurgeStep(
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
          Set<String> prefixesToDelete = new LinkedHashSet<>();
          Set<String> keysToDelete = new LinkedHashSet<>();

          // Layer 2: delete jobs of unreferenced expired versions (job_outbox first, then job).
          List<JobRecord> jobsToDelete =
              jdbc.query(
                  "SELECT j.job_id, j.version_id, j.job_type, j.result_ref"
                      + " FROM processing_job j"
                      + " JOIN score_version sv ON sv.version_id = j.version_id"
                      + " WHERE sv.version_status IN ('DISCARDED', 'SUPERSEDED')"
                      + "   AND sv.status_changed_at <= :cutoff"
                      + "   AND NOT EXISTS ("
                      + "       SELECT 1 FROM practice_session ps"
                      + "       WHERE ps.version_id = sv.version_id"
                      + "   )"
                      + " ORDER BY j.job_id ASC",
                  params,
                  (rs, rowNum) ->
                      new JobRecord(
                          rs.getObject("job_id", UUID.class),
                          rs.getObject("version_id", UUID.class),
                          JobType.valueOf(rs.getString("job_type")),
                          rs.getString("result_ref")));

          if (!jobsToDelete.isEmpty()) {
            List<UUID> deleteIds = jobsToDelete.stream().map(JobRecord::jobId).toList();
            for (int start = 0; start < deleteIds.size(); start += BATCH_SIZE) {
              List<UUID> batch =
                  deleteIds.subList(start, Math.min(start + BATCH_SIZE, deleteIds.size()));
              MapSqlParameterSource batchParams = new MapSqlParameterSource("jobIds", batch);
              jdbc.update("DELETE FROM job_outbox WHERE job_id IN (:jobIds)", batchParams);
              jdbc.update("DELETE FROM processing_job WHERE job_id IN (:jobIds)", batchParams);
            }
            for (JobRecord job : jobsToDelete) {
              collectArtifactTargets(job, prefixesToDelete, keysToDelete);
            }
          }

          // Layer 1 on retained (session-referenced) expired versions: keep job row, clear
          // result_ref and delete S3 artifact once both the version and the artifact passed cutoff.
          List<JobRecord> retainedJobsToClear =
              jdbc.query(
                  "SELECT j.job_id, j.version_id, j.job_type, j.result_ref"
                      + " FROM processing_job j"
                      + " JOIN score_version sv ON sv.version_id = j.version_id"
                      + " WHERE sv.version_status IN ('DISCARDED', 'SUPERSEDED')"
                      + "   AND sv.status_changed_at <= :cutoff"
                      + "   AND j.result_ref IS NOT NULL"
                      + "   AND COALESCE(j.finished_at, j.requested_at) <= :cutoff"
                      + "   AND EXISTS ("
                      + "       SELECT 1 FROM practice_session ps"
                      + "       WHERE ps.version_id = sv.version_id"
                      + "   )"
                      + " ORDER BY j.job_id ASC",
                  params,
                  (rs, rowNum) ->
                      new JobRecord(
                          rs.getObject("job_id", UUID.class),
                          rs.getObject("version_id", UUID.class),
                          JobType.valueOf(rs.getString("job_type")),
                          rs.getString("result_ref")));

          if (!retainedJobsToClear.isEmpty()) {
            List<UUID> clearIds = retainedJobsToClear.stream().map(JobRecord::jobId).toList();
            for (int start = 0; start < clearIds.size(); start += BATCH_SIZE) {
              List<UUID> batch =
                  clearIds.subList(start, Math.min(start + BATCH_SIZE, clearIds.size()));
              jdbc.update(
                  "UPDATE processing_job SET result_ref = NULL WHERE job_id IN (:jobIds)",
                  new MapSqlParameterSource("jobIds", batch));
            }
            for (JobRecord job : retainedJobsToClear) {
              collectArtifactTargets(job, prefixesToDelete, keysToDelete);
            }
          }

          List<String> finalPrefixes = List.copyOf(prefixesToDelete);
          List<String> finalKeys = filterStillReferencedResultRefs(keysToDelete);
          scheduleStorageCleanupAfterCommit(finalPrefixes, finalKeys);
        });
  }

  private static void collectArtifactTargets(
      JobRecord job, Set<String> prefixesToDelete, Set<String> keysToDelete) {
    if (job.jobType() == JobType.RECOGNITION) {
      prefixesToDelete.add(recognitionJobPrefix(job.versionId(), job.jobId()));
      return;
    }
    String resultRef = job.resultRef();
    if (resultRef == null || resultRef.isBlank()) {
      return;
    }
    if (resultRef.endsWith("/")) {
      prefixesToDelete.add(resultRef);
    } else {
      keysToDelete.add(resultRef);
    }
  }

  private List<String> filterStillReferencedResultRefs(Set<String> candidateKeys) {
    if (candidateKeys.isEmpty()) {
      return List.of();
    }
    Set<String> unreferenced = new LinkedHashSet<>(candidateKeys);
    List<String> list = new ArrayList<>(unreferenced);
    for (int start = 0; start < list.size(); start += BATCH_SIZE) {
      List<String> batch = list.subList(start, Math.min(start + BATCH_SIZE, list.size()));
      List<String> stillReferenced =
          jdbc.queryForList(
              "SELECT DISTINCT result_ref FROM processing_job WHERE result_ref IN (:refs)",
              new MapSqlParameterSource("refs", batch),
              String.class);
      unreferenced.removeAll(stillReferenced);
    }
    return List.copyOf(unreferenced);
  }

  private void scheduleStorageCleanupAfterCommit(List<String> prefixes, List<String> keys) {
    if (prefixes.isEmpty() && keys.isEmpty()) {
      return;
    }
    if (TransactionSynchronizationManager.isSynchronizationActive()) {
      TransactionSynchronizationManager.registerSynchronization(
          new TransactionSynchronization() {
            @Override
            public void afterCommit() {
              deleteStorageBestEffort(prefixes, keys);
            }
          });
    } else {
      deleteStorageBestEffort(prefixes, keys);
    }
  }

  private void deleteStorageBestEffort(List<String> prefixes, List<String> keys) {
    for (String prefix : prefixes) {
      try {
        objectStore.deletePrefix(prefix);
      } catch (RuntimeException exception) {
        LOG.warn("Failed to delete job artifact prefix {}", prefix, exception);
      }
    }
    for (String key : keys) {
      try {
        objectStore.delete(key);
      } catch (RuntimeException exception) {
        LOG.warn("Failed to delete job artifact object {}", key, exception);
      }
    }
  }

  private static String recognitionJobPrefix(UUID versionId, UUID jobId) {
    return "recognition/" + versionId + "/" + jobId + "/";
  }

  private record JobRecord(UUID jobId, UUID versionId, JobType jobType, String resultRef) {}
}
