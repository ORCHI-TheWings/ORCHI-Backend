package com.thewings.orchi.jobs;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

/** Persistence access for {@link ProcessingJob}. */
public interface ProcessingJobRepository extends JpaRepository<ProcessingJob, UUID> {

  /** Locks and returns the job row until the surrounding transaction commits or rolls back. */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select j from ProcessingJob j where j.id = :jobId")
  Optional<ProcessingJob> findByIdForUpdate(UUID jobId);

  /**
   * Locks and returns all {@code QUEUED} or {@code RUNNING} jobs on {@code versionId} in ascending
   * ID order until the surrounding transaction commits or rolls back.
   */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query(
      "select j from ProcessingJob j"
          + " where j.versionId = :versionId"
          + " and j.status in (com.thewings.orchi.jobs.JobStatus.QUEUED,"
          + " com.thewings.orchi.jobs.JobStatus.RUNNING)"
          + " order by j.id asc")
  List<ProcessingJob> findActiveByVersionIdOrderByIdAscForUpdate(UUID versionId);

  /** Returns the most recently requested job of {@code jobType} on {@code versionId}. */
  Optional<ProcessingJob> findFirstByVersionIdAndJobTypeOrderByRequestedAtDescIdDesc(
      UUID versionId, JobType jobType);

  /**
   * Returns reusable jobs of {@code jobType} on {@code versionId} (queued, running, or succeeded
   * with a non-blank {@code resultRef}), newest first.
   */
  @Query(
      "select j from ProcessingJob j"
          + " where j.versionId = :versionId and j.jobType = :jobType"
          + " and (j.status in (com.thewings.orchi.jobs.JobStatus.QUEUED,"
          + " com.thewings.orchi.jobs.JobStatus.RUNNING)"
          + " or (j.status = com.thewings.orchi.jobs.JobStatus.SUCCEEDED"
          + " and j.resultRef is not null and trim(j.resultRef) <> ''))"
          + " order by j.requestedAt desc, j.id desc")
  List<ProcessingJob> findReusable(UUID versionId, JobType jobType, Pageable pageable);

  /** Returns a page of jobs for {@code versionId}. */
  Page<ProcessingJob> findByVersionId(UUID versionId, Pageable pageable);

  /**
   * Returns IDs of {@code RUNNING} jobs in {@code jobTypes} whose {@code startedAt} is at or before
   * {@code startedBefore}, ordered by {@code job_id} to avoid lock-order deadlocks.
   */
  @Query(
      "select j.id from ProcessingJob j"
          + " where j.status = com.thewings.orchi.jobs.JobStatus.RUNNING"
          + " and j.jobType in :jobTypes"
          + " and j.startedAt is not null"
          + " and j.startedAt <= :startedBefore"
          + " order by j.id asc")
  List<UUID> findTimedOutRunningJobIds(Set<JobType> jobTypes, Instant startedBefore);
}
