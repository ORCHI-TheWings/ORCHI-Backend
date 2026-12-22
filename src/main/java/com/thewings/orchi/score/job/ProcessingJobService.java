package com.thewings.orchi.score.job;

import com.thewings.orchi.common.error.DomainException;
import com.thewings.orchi.common.error.HttpProblem;
import com.thewings.orchi.common.page.PageParams;
import com.thewings.orchi.common.storage.ObjectStore;
import com.thewings.orchi.common.storage.PresignedDownload;
import com.thewings.orchi.jobs.JobService;
import com.thewings.orchi.jobs.JobStatus;
import com.thewings.orchi.jobs.JobType;
import com.thewings.orchi.jobs.ProcessingJob;
import com.thewings.orchi.score.Score;
import com.thewings.orchi.score.ScoreLock;
import com.thewings.orchi.score.ScoreRepository;
import com.thewings.orchi.score.ScoreVersion;
import com.thewings.orchi.score.access.ScoreAccess;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Processing job API service ({@code /score-versions/{versionId}/processing-jobs} and {@code
 * /processing-jobs/{jobId}}, specification §5.10).
 *
 * <p>Visibility of every job operation follows {@code VERSION_VIEWER} on the target version. {@code
 * PDF_EXPORT} creation acquires {@link ScoreLock} as the first statement in its transaction so
 * concurrent requests for the same version serialize and reuse a single active or completed job.
 */
@Service
public class ProcessingJobService {

  private static final Sort NEWEST_FIRST =
      Sort.by(Sort.Order.desc("requestedAt"), Sort.Order.desc("id"));

  private final ScoreRepository scores;
  private final ScoreLock scoreLock;
  private final ScoreAccess scoreAccess;
  private final JobService jobService;
  private final ObjectStore objectStore;
  private final Duration urlTtl;

  ProcessingJobService(
      ScoreRepository scores,
      ScoreLock scoreLock,
      ScoreAccess scoreAccess,
      JobService jobService,
      ObjectStore objectStore,
      @Value("${orchi.storage.url-ttl:10m}") Duration urlTtl) {
    this.scores = scores;
    this.scoreLock = scoreLock;
    this.scoreAccess = scoreAccess;
    this.jobService = jobService;
    this.objectStore = objectStore;
    this.urlTtl = urlTtl;
  }

  /**
   * Outcome of {@link #createProcessingJob}.
   *
   * @param job the newly created or reused processing job
   * @param created {@code true} when a new job was created ({@code 201}), {@code false} when an
   *     existing job was reused ({@code 200})
   */
  public record CreateOutcome(ProcessingJobResponse job, boolean created) {}

  /**
   * Returns a page of processing jobs on {@code versionId}, newest first ({@code
   * VERSION_VIEWER(v)}).
   */
  @Transactional(readOnly = true)
  public ProcessingJobPage listProcessingJobs(UUID callerId, UUID versionId, PageParams paging) {
    scoreAccess.requireVersionViewer(callerId, versionId);
    Page<ProcessingJobResponse> page =
        jobService.list(versionId, paging.toPageable(NEWEST_FIRST)).map(this::toResponse);
    return ProcessingJobPage.of(page);
  }

  /**
   * Requests a {@code PDF_EXPORT} job on {@code versionId} under {@link ScoreLock}, reusing an
   * existing {@code QUEUED}, {@code RUNNING} or {@code SUCCEEDED}-with-{@code resultRef} job when
   * present ({@code VERSION_VIEWER(v)}).
   */
  @Transactional
  public CreateOutcome createProcessingJob(
      UUID callerId, UUID versionId, ProcessingJobCreateRequest request) {
    if (request == null || request.jobType() != JobType.PDF_EXPORT) {
      throw new IllegalArgumentException("Only PDF_EXPORT can be requested");
    }
    ScoreVersion version = scoreLock.acquireVersion(versionId);
    Score score =
        scores
            .findById(version.getScoreId())
            .orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
    scoreAccess.requireVersionViewer(callerId, version, score);

    Optional<ProcessingJob> reusable = jobService.findReusable(JobType.PDF_EXPORT, versionId);
    if (reusable.isPresent()) {
      return new CreateOutcome(toResponse(reusable.get()), false);
    }
    ProcessingJob created = jobService.submit(JobType.PDF_EXPORT, versionId, callerId);
    return new CreateOutcome(toResponse(created), true);
  }

  /**
   * Returns one processing job ({@code VERSION_VIEWER(target version)}), including a fresh
   * presigned download URL for a completed {@code PDF_EXPORT} with {@code resultRef}.
   */
  @Transactional(readOnly = true)
  public ProcessingJobResponse getProcessingJob(UUID callerId, UUID jobId) {
    ProcessingJob job = jobService.get(jobId);
    scoreAccess.requireVersionViewer(callerId, job.getVersionId());
    return toResponse(job);
  }

  private ProcessingJobResponse toResponse(ProcessingJob job) {
    PresignedDownload download =
        hasPdfDownload(job) ? objectStore.presignGet(job.getResultRef(), urlTtl) : null;
    return ProcessingJobResponse.of(job, download);
  }

  private static boolean hasPdfDownload(ProcessingJob job) {
    return job.getJobType() == JobType.PDF_EXPORT
        && job.getStatus() == JobStatus.SUCCEEDED
        && job.getResultRef() != null
        && !job.getResultRef().isBlank();
  }
}
