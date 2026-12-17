package com.thewings.orci.score.job;

import com.thewings.orci.jobs.JobType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

/**
 * Body of {@code POST /score-versions/{versionId}/processing-jobs}. Only {@code PDF_EXPORT} jobs
 * may be requested by clients.
 *
 * @param jobType must be {@code PDF_EXPORT}
 */
@Schema(name = "ProcessingJobCreateRequest")
public record ProcessingJobCreateRequest(
    @NotNull @PdfExportOnly @Schema(allowableValues = "PDF_EXPORT") JobType jobType) {}
