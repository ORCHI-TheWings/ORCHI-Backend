package com.thewings.orchi.score.job;

import com.thewings.orchi.common.page.PageParams;
import com.thewings.orchi.common.web.ApiPaths;
import com.thewings.orchi.score.job.ProcessingJobService.CreateOutcome;
import com.thewings.orchi.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Processing job operations, {@code /api/v1/processing-jobs} and {@code
 * /api/v1/score-versions/{versionId}/processing-jobs} (specification §5.10).
 */
@Tag(name = "작업")
@RestController
@RequestMapping(ApiPaths.V1)
public class ProcessingJobController {

  private final ProcessingJobService processingJobService;

  ProcessingJobController(ProcessingJobService processingJobService) {
    this.processingJobService = processingJobService;
  }

  /** {@code listProcessingJobs} ({@code VERSION_VIEWER(v)}): paged jobs of a version. */
  @GetMapping("/score-versions/{versionId}/processing-jobs")
  public ProcessingJobPage listProcessingJobs(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID versionId,
      @Valid @ParameterObject PageParams paging) {
    return processingJobService.listProcessingJobs(caller.userId(), versionId, paging);
  }

  /**
   * {@code createProcessingJob} ({@code VERSION_VIEWER(v)}): requests a {@code PDF_EXPORT} job or
   * reuses an existing active or completed-with-artifact job on the same version.
   */
  @PostMapping("/score-versions/{versionId}/processing-jobs")
  @ApiResponse(responseCode = "200", description = "재사용한 기존 job")
  @ApiResponse(responseCode = "201", description = "새 job 생성됨")
  public ResponseEntity<ProcessingJobResponse> createProcessingJob(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID versionId,
      @Valid @RequestBody ProcessingJobCreateRequest request) {
    CreateOutcome outcome =
        processingJobService.createProcessingJob(caller.userId(), versionId, request);
    if (outcome.created()) {
      return ResponseEntity.created(
              ApiPaths.location("/processing-jobs/{jobId}", outcome.job().jobId()))
          .body(outcome.job());
    }
    return ResponseEntity.ok(outcome.job());
  }

  /** {@code getProcessingJob} ({@code VERSION_VIEWER(대상 버전)}): polls one job's status. */
  @GetMapping("/processing-jobs/{jobId}")
  public ProcessingJobResponse getProcessingJob(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID jobId) {
    return processingJobService.getProcessingJob(caller.userId(), jobId);
  }
}
