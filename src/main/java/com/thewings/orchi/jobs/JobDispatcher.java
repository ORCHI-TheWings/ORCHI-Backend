package com.thewings.orchi.jobs;

import java.time.Duration;

/**
 * Schedules delivery of a queued {@link ProcessingJob} to its downstream worker.
 *
 * <p>Called inside the same database transaction that creates or re-queues the job row.
 */
public interface JobDispatcher {

  /**
   * Dispatches the next attempt of {@code job} after {@code delay}.
   *
   * @param job read-only snapshot of the queued job (the dispatched attempt is {@code job.attempt()
   *     + 1})
   * @param delay delivery delay before a worker should pick up the request
   */
  void dispatch(JobView job, Duration delay);
}
