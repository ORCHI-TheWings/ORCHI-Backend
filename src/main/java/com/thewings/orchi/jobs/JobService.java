package com.thewings.orchi.jobs;

import com.thewings.orchi.common.error.DomainException;
import com.thewings.orchi.common.error.HttpProblem;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Lifecycle manager for {@link ProcessingJob}: submission, queries, worker event handling, retries
 * and watchdog sweeping (AI integration specification sections 6.2 and 6.4).
 */
@Service
public class JobService {

  private static final Logger LOG = LoggerFactory.getLogger(JobService.class);

  /** Error code recorded when a {@link JobResultHandler} throws {@link ResultInvalidException}. */
  public static final String RESULT_INVALID_ERROR_CODE = "result_invalid";

  /**
   * Error code recorded when a {@code RUNNING} job exceeds {@code orchi.jobs.recognition-timeout}.
   */
  public static final String TIMEOUT_ERROR_CODE = "timeout";

  /** Error code recorded when an active job is cancelled because its version was discarded. */
  public static final String VERSION_DISCARDED = "version_discarded";

  /**
   * Error code recorded when an active job is cancelled because its version was superseded by a
   * newer published version.
   */
  public static final String VERSION_SUPERSEDED = "version_superseded";

  private final ProcessingJobRepository jobs;
  private final JobOutboxRepository outbox;
  private final JobDispatcher dispatcher;
  private final Map<JobType, JobResultHandler> handlers;
  private final JobsProperties properties;
  private final Clock clock;
  private final TransactionTemplate perJobTx;

  /** Creates a job service wired with the registered result handlers and dispatcher. */
  public JobService(
      ProcessingJobRepository jobs,
      JobOutboxRepository outbox,
      JobDispatcher dispatcher,
      List<JobResultHandler> handlers,
      JobsProperties properties,
      Clock clock,
      PlatformTransactionManager transactionManager) {
    this.jobs = Objects.requireNonNull(jobs, "jobs");
    this.outbox = Objects.requireNonNull(outbox, "outbox");
    this.dispatcher = Objects.requireNonNull(dispatcher, "dispatcher");
    this.properties = Objects.requireNonNull(properties, "properties");
    this.clock = Objects.requireNonNull(clock, "clock");
    this.perJobTx =
        new TransactionTemplate(Objects.requireNonNull(transactionManager, "transactionManager"));
    this.perJobTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    Map<JobType, JobResultHandler> byType = new EnumMap<>(JobType.class);
    for (JobResultHandler handler : Objects.requireNonNull(handlers, "handlers")) {
      JobType handled = Objects.requireNonNull(handler.handles(), "handler.handles()");
      if (byType.put(handled, handler) != null) {
        throw new IllegalStateException("Duplicate JobResultHandler for " + handled);
      }
    }
    this.handlers = Map.copyOf(byType);
  }

  /**
   * Submits a new {@code QUEUED} job with {@code attempt = 0} inside the caller's transaction and
   * invokes {@link JobDispatcher#dispatch(JobView, Duration)} with {@link Duration#ZERO}.
   *
   * @param type kind of job
   * @param versionId target score version
   * @param requestedByOrNull requesting user ID, or {@code null} for system-initiated jobs
   * @return the persisted job
   */
  @Transactional
  public ProcessingJob submit(JobType type, UUID versionId, UUID requestedByOrNull) {
    ProcessingJob job = new ProcessingJob(type, versionId, requestedByOrNull, clock.instant());
    jobs.saveAndFlush(job);
    dispatcher.dispatch(JobView.of(job), Duration.ZERO);
    return job;
  }

  /**
   * Finds an existing reusable job of {@code type} on {@code versionId}: {@code QUEUED}, {@code
   * RUNNING}, or {@code SUCCEEDED} with a non-blank {@code resultRef}.
   */
  @Transactional(readOnly = true)
  public Optional<ProcessingJob> findReusable(JobType type, UUID versionId) {
    Objects.requireNonNull(type, "type");
    Objects.requireNonNull(versionId, "versionId");
    return jobs.findReusable(versionId, type, PageRequest.of(0, 1)).stream().findFirst();
  }

  /** Returns the most recently submitted job of {@code type} on {@code versionId}. */
  @Transactional(readOnly = true)
  public Optional<ProcessingJob> latest(JobType type, UUID versionId) {
    Objects.requireNonNull(type, "type");
    Objects.requireNonNull(versionId, "versionId");
    return jobs.findFirstByVersionIdAndJobTypeOrderByRequestedAtDescIdDesc(versionId, type);
  }

  /**
   * Returns the job with {@code jobId}.
   *
   * @throws DomainException {@code 404} when no job has this ID
   */
  @Transactional(readOnly = true)
  public ProcessingJob get(UUID jobId) {
    Objects.requireNonNull(jobId, "jobId");
    return jobs.findById(jobId).orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
  }

  /** Returns a page of jobs for {@code versionId}. */
  @Transactional(readOnly = true)
  public Page<ProcessingJob> list(UUID versionId, Pageable pageable) {
    Objects.requireNonNull(versionId, "versionId");
    Objects.requireNonNull(pageable, "pageable");
    return jobs.findByVersionId(versionId, pageable);
  }

  /**
   * Transitions a queued job to {@code RUNNING} for the next attempt ({@code attempt + 1}) with
   * {@code startedAt}; terminal, already-running, or max-attempt jobs are ignored.
   */
  @Transactional
  public void markRunning(UUID jobId, Instant startedAt) {
    Objects.requireNonNull(jobId, "jobId");
    Objects.requireNonNull(startedAt, "startedAt");
    ProcessingJob job = lockJob(jobId);
    if (job.isTerminal()
        || job.getStatus() == JobStatus.RUNNING
        || job.getAttempt() >= properties.maxAttempts()) {
      return;
    }
    job.markRunning(startedAt);
    jobs.saveAndFlush(job);
  }

  /**
   * Applies the registered handler (if any) and transitions the job to {@code SUCCEEDED} in one
   * transaction; terminal jobs are ignored.
   *
   * <p>If the handler throws {@link ResultInvalidException}, the job transitions to {@code FAILED}
   * with {@code errorCode = "result_invalid"} and {@link JobResultHandler#onFailed} is called in
   * the same transaction.
   */
  @Transactional
  public void succeed(UUID jobId, JobOutcome outcome) {
    Objects.requireNonNull(jobId, "jobId");
    Objects.requireNonNull(outcome, "outcome");
    ProcessingJob job = lockJob(jobId);
    if (job.isTerminal()) {
      return;
    }
    applySucceed(job, outcome, clock.instant());
  }

  /**
   * Transitions the job to terminal {@code FAILED} with {@code errorCode} and invokes {@link
   * JobResultHandler#onFailed} in the same transaction; terminal jobs are ignored.
   */
  @Transactional
  public void fail(UUID jobId, String errorCode) {
    Objects.requireNonNull(jobId, "jobId");
    Objects.requireNonNull(errorCode, "errorCode");
    ProcessingJob job = lockJob(jobId);
    if (job.isTerminal()) {
      return;
    }
    applyFail(job, errorCode, clock.instant());
  }

  /**
   * Cancels all {@code QUEUED} and {@code RUNNING} jobs on {@code versionId} by locking them with
   * {@code FOR UPDATE}, transitioning each to terminal {@code FAILED} with {@code errorCode}, and
   * invoking {@link JobResultHandler#onFailed} in the same transaction.
   *
   * @param versionId score version whose active jobs should be cancelled
   * @param errorCode terminal error code recorded on each cancelled job
   * @return number of jobs cancelled
   */
  @Transactional
  public int cancelActive(UUID versionId, String errorCode) {
    return cancelActive(versionId, errorCode, EnumSet.allOf(JobType.class));
  }

  /**
   * Cancels all {@code QUEUED} and {@code RUNNING} jobs on {@code versionId} whose type is in
   * {@code types} by locking active job rows with {@code FOR UPDATE}, transitioning each matching
   * job to terminal {@code FAILED} with {@code errorCode}, and invoking {@link
   * JobResultHandler#onFailed} in the same transaction.
   *
   * @param versionId score version whose matching active jobs should be cancelled
   * @param errorCode terminal error code recorded on each cancelled job
   * @param types job types eligible for cancellation
   * @return number of jobs cancelled
   */
  @Transactional
  public int cancelActive(UUID versionId, String errorCode, Set<JobType> types) {
    Objects.requireNonNull(versionId, "versionId");
    Objects.requireNonNull(errorCode, "errorCode");
    Objects.requireNonNull(types, "types");
    if (types.isEmpty()) {
      return 0;
    }
    List<ProcessingJob> active = jobs.findActiveByVersionIdOrderByIdAscForUpdate(versionId);
    if (active.isEmpty()) {
      return 0;
    }
    Instant now = clock.instant();
    int cancelled = 0;
    for (ProcessingJob job : active) {
      if (types.contains(job.getJobType())) {
        applyFail(job, errorCode, now);
        cancelled++;
      }
    }
    return cancelled;
  }

  /**
   * Processes one worker lifecycle event under a {@code FOR UPDATE} lock according to AI
   * integration specification section 6.4.
   *
   * @param event worker event
   * @return whether the event was applied, ignored or targeted an unknown job
   */
  @Transactional
  public EventResult onEvent(JobEvent event) {
    Objects.requireNonNull(event, "event");
    Optional<ProcessingJob> found = jobs.findByIdForUpdate(event.jobId());
    if (found.isEmpty()) {
      return EventResult.UNKNOWN_JOB;
    }
    ProcessingJob job = found.get();
    if ((event.jobType() != null && event.jobType() != job.getJobType())
        || (event.versionId() != null && !event.versionId().equals(job.getVersionId()))) {
      return EventResult.IGNORED;
    }
    if (job.isTerminal()) {
      return EventResult.IGNORED;
    }

    Instant now = clock.instant();
    int currentAttempt = job.getAttempt();
    int eventAttempt = event.attempt();
    if (job.getStatus() == JobStatus.QUEUED) {
      if (eventAttempt != currentAttempt + 1) {
        return EventResult.IGNORED;
      }
      Instant startedAt = resolveStartedAt(job, event.startedAt(), now);
      job.acceptAttempt(eventAttempt, startedAt, event.workerVersion());
    } else if (job.getStatus() == JobStatus.RUNNING) {
      if (eventAttempt != currentAttempt || event.eventType() == JobEventType.STARTED) {
        return EventResult.IGNORED;
      }
      job.updateWorkerVersion(event.workerVersion());
    } else {
      return EventResult.IGNORED;
    }

    switch (event.eventType()) {
      case STARTED -> {
        job.enterRunning();
        jobs.saveAndFlush(job);
      }
      case SUCCEEDED -> {
        String resultRef = resolveResultRef(job, event.result());
        JobOutcome outcome = new JobOutcome(resultRef, event.workerVersion(), event.result());
        applySucceed(job, outcome, now);
      }
      case FAILED -> {
        JobError error = event.error();
        handleFailure(job, error.code(), error.retryable(), now);
      }
      default -> throw new IllegalStateException("Unsupported event type: " + event.eventType());
    }
    return EventResult.APPLIED;
  }

  /**
   * Runs the watchdog sweep at {@code now} (AI integration specification section 6.4):
   *
   * <ul>
   *   <li>{@code RUNNING} dispatch-type jobs whose {@code startedAt + recognitionTimeout <= now}
   *       are treated as receiving {@code FAILED timeout, retryable: true}.
   *   <li>{@code QUEUED} dispatch-type jobs with no unpublished outbox row whose latest outbox row
   *       has {@code published_at + dispatchWaitLimit <= now} get a fresh outbox row for the same
   *       attempt with zero delay.
   * </ul>
   *
   * <p>Each candidate job runs in its own {@code REQUIRES_NEW} transaction in ascending {@code
   * job_id} order so a failure on one job does not roll back or block other jobs.
   *
   * @param now current instant evaluated by the watchdog
   * @return number of jobs acted upon
   */
  public int sweep(Instant now) {
    Objects.requireNonNull(now, "now");
    Set<JobType> dispatchTypes = properties.dispatchTypes();
    if (dispatchTypes.isEmpty()) {
      return 0;
    }

    int handled = 0;
    Instant timeoutCutoff = now.minus(properties.recognitionTimeout());
    for (UUID jobId : jobs.findTimedOutRunningJobIds(dispatchTypes, timeoutCutoff)) {
      try {
        Boolean acted =
            perJobTx.execute(
                status -> sweepTimedOutRunningJob(jobId, dispatchTypes, timeoutCutoff, now));
        if (Boolean.TRUE.equals(acted)) {
          handled++;
        }
      } catch (RuntimeException exception) {
        LOG.error("Failed to sweep timed-out running job {}", jobId, exception);
      }
    }

    Instant waitCutoff = now.minus(properties.dispatchWaitLimit());
    for (UUID jobId : outbox.findQueuedJobIdsWithStaleOutbox(dispatchTypes, waitCutoff)) {
      try {
        Boolean acted =
            perJobTx.execute(status -> sweepStaleQueuedJob(jobId, dispatchTypes, waitCutoff));
        if (Boolean.TRUE.equals(acted)) {
          handled++;
        }
      } catch (RuntimeException exception) {
        LOG.error("Failed to sweep stale queued job {}", jobId, exception);
      }
    }

    return handled;
  }

  private boolean sweepTimedOutRunningJob(
      UUID jobId, Set<JobType> dispatchTypes, Instant timeoutCutoff, Instant now) {
    Optional<ProcessingJob> found = jobs.findByIdForUpdate(jobId);
    if (found.isEmpty()) {
      return false;
    }
    ProcessingJob job = found.get();
    if (job.getStatus() != JobStatus.RUNNING
        || !dispatchTypes.contains(job.getJobType())
        || job.getStartedAt() == null
        || job.getStartedAt().isAfter(timeoutCutoff)) {
      return false;
    }
    handleFailure(job, TIMEOUT_ERROR_CODE, true, now);
    return true;
  }

  private boolean sweepStaleQueuedJob(UUID jobId, Set<JobType> dispatchTypes, Instant waitCutoff) {
    Optional<ProcessingJob> found = jobs.findByIdForUpdate(jobId);
    if (found.isEmpty()) {
      return false;
    }
    ProcessingJob job = found.get();
    if (job.getStatus() != JobStatus.QUEUED
        || !dispatchTypes.contains(job.getJobType())
        || !outbox.isEligibleForRedispatch(jobId, waitCutoff)) {
      return false;
    }
    dispatcher.dispatch(JobView.of(job), Duration.ZERO);
    return true;
  }

  private ProcessingJob lockJob(UUID jobId) {
    return jobs.findByIdForUpdate(jobId)
        .orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
  }

  private void applySucceed(ProcessingJob job, JobOutcome outcome, Instant finishedAt) {
    JobResultHandler handler = handlers.get(job.getJobType());
    if (handler != null) {
      try {
        handler.apply(JobView.of(job), outcome);
      } catch (ResultInvalidException exception) {
        applyFail(job, RESULT_INVALID_ERROR_CODE, finishedAt);
        return;
      }
    }
    job.succeed(outcome.resultRef(), outcome.workerVersion(), finishedAt);
    jobs.saveAndFlush(job);
  }

  private void handleFailure(
      ProcessingJob job, String errorCode, boolean retryable, Instant finishedAt) {
    if (!retryable || job.getAttempt() >= properties.maxAttempts()) {
      applyFail(job, errorCode, finishedAt);
      return;
    }
    job.requeueForRetry();
    jobs.saveAndFlush(job);
    dispatcher.dispatch(JobView.of(job), retryDelay(job.getAttempt()));
  }

  private void applyFail(ProcessingJob job, String errorCode, Instant finishedAt) {
    job.fail(errorCode, finishedAt);
    jobs.saveAndFlush(job);
    JobResultHandler handler = handlers.get(job.getJobType());
    if (handler != null) {
      handler.onFailed(JobView.of(job), errorCode);
    }
  }

  private Duration retryDelay(int completedAttempt) {
    List<Duration> delays = properties.retryDelays();
    if (delays.isEmpty()) {
      return Duration.ZERO;
    }
    int index = Math.max(0, Math.min(completedAttempt - 1, delays.size() - 1));
    return delays.get(index);
  }

  private Instant resolveStartedAt(ProcessingJob job, Instant reportedStartedAt, Instant now) {
    if (reportedStartedAt == null) {
      return now;
    }
    Instant maxAllowed = now.plus(properties.clockSkewTolerance());
    if (reportedStartedAt.isBefore(job.getRequestedAt()) || reportedStartedAt.isAfter(maxAllowed)) {
      return now;
    }
    return reportedStartedAt;
  }

  private static String resolveResultRef(ProcessingJob job, Map<String, Object> result) {
    if (job.getJobType() == JobType.RECOGNITION) {
      return "recognition/" + job.getVersionId() + "/" + job.getId() + "/" + job.getAttempt() + "/";
    }
    if (result != null && result.get("resultRef") instanceof String ref) {
      return ref;
    }
    return null;
  }
}
