package com.thewings.orchi.jobs;

import java.util.Map;

/**
 * Outcome recorded when a {@link ProcessingJob} succeeds.
 *
 * @param resultRef object storage key or prefix for the output, or {@code null}
 * @param workerVersion worker version string, or {@code null} to keep the existing value
 * @param result job-type-specific result payload passed to {@link JobResultHandler}, or {@code
 *     null}
 */
public record JobOutcome(String resultRef, String workerVersion, Map<String, Object> result) {}
