package com.thewings.orchi.support;

import com.thewings.orchi.jobs.JobOutcome;
import com.thewings.orchi.jobs.JobService;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Test-only helper for completing processing jobs through the same {@link JobService} transitions
 * used in production.
 */
public final class JobFixtures {

  /** Worker version recorded by fixture completions. */
  public static final String FIXTURE_WORKER_VERSION = "orchi-test-fixture/1.0";

  private static final byte[] DEFAULT_PDF_BYTES =
      "%PDF-1.4\n% ORCHI test PDF fixture\n".getBytes(StandardCharsets.US_ASCII);

  private final JobService jobService;
  private final StorageFixtures storage;

  /** Creates job fixtures backed by {@code jobService} and {@code storage}. */
  public JobFixtures(JobService jobService, StorageFixtures storage) {
    this.jobService = Objects.requireNonNull(jobService, "jobService");
    this.storage = Objects.requireNonNull(storage, "storage");
  }

  /**
   * Uploads minimal PDF bytes to {@code key} in MinIO and succeeds {@code jobId} with {@code
   * resultRef = key}.
   */
  public void succeedPdf(UUID jobId, String key) {
    succeedPdf(jobId, key, DEFAULT_PDF_BYTES);
  }

  /**
   * Uploads {@code pdfBytes} to {@code key} in MinIO and succeeds {@code jobId} with {@code
   * resultRef = key}.
   */
  public void succeedPdf(UUID jobId, String key, byte[] pdfBytes) {
    Objects.requireNonNull(jobId, "jobId");
    Objects.requireNonNull(key, "key");
    Objects.requireNonNull(pdfBytes, "pdfBytes");
    storage.put(key, pdfBytes, "application/pdf");
    jobService.succeed(jobId, new JobOutcome(key, FIXTURE_WORKER_VERSION, Map.of()));
  }
}
