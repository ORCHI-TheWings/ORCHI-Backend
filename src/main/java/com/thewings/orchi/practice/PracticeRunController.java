package com.thewings.orchi.practice;

import com.thewings.orchi.common.web.ApiPaths;
import com.thewings.orchi.practice.PracticeRunService.RunCreateOutcome;
import com.thewings.orchi.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Practice run and comprehensive feedback operations (specification §5.16 and §5.17). */
@Tag(name = "연습")
@RestController
@RequestMapping(ApiPaths.V1)
public class PracticeRunController {

  private final PracticeRunService runService;

  PracticeRunController(PracticeRunService runService) {
    this.runService = runService;
  }

  /** {@code listPracticeRuns} ({@code SELF}): lists all runs of a session. */
  @GetMapping("/practice-sessions/{sessionId}/practice-runs")
  public List<PracticeRunResponse> listPracticeRuns(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID sessionId) {
    return runService.listPracticeRuns(caller.userId(), sessionId);
  }

  /**
   * {@code createPracticeRun} ({@code SELF}): stores a finished run with its feedbacks, or replays
   * an identical idempotent request for {@code (sessionId, runNumber)}.
   */
  @PostMapping("/practice-sessions/{sessionId}/practice-runs")
  @ApiResponse(responseCode = "200", description = "같은 runNumber·같은 본문으로 이미 저장된 회차")
  @ApiResponse(responseCode = "201", description = "생성됨")
  public ResponseEntity<PracticeRunResponse> createPracticeRun(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID sessionId,
      @Valid @RequestBody PracticeRunCreateRequest request) {
    RunCreateOutcome outcome = runService.createPracticeRun(caller.userId(), sessionId, request);
    if (outcome.created()) {
      return ResponseEntity.created(
              ApiPaths.location("/practice-runs/{runId}", outcome.run().runId()))
          .body(outcome.run());
    }
    return ResponseEntity.ok(outcome.run());
  }

  /** {@code getPracticeRun} ({@code SELF}): returns one practice run. */
  @GetMapping("/practice-runs/{runId}")
  public PracticeRunResponse getPracticeRun(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID runId) {
    return runService.getPracticeRun(caller.userId(), runId);
  }

  /**
   * {@code listComprehensiveFeedbacks} ({@code SELF}): lists all comprehensive feedbacks of a run.
   */
  @GetMapping("/practice-runs/{runId}/comprehensive-feedbacks")
  public List<ComprehensiveFeedbackResponse> listComprehensiveFeedbacks(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID runId) {
    return runService.listComprehensiveFeedbacks(caller.userId(), runId);
  }

  /** {@code getComprehensiveFeedback} ({@code SELF}): returns one comprehensive feedback. */
  @GetMapping("/comprehensive-feedbacks/{feedbackId}")
  public ComprehensiveFeedbackResponse getComprehensiveFeedback(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID feedbackId) {
    return runService.getComprehensiveFeedback(caller.userId(), feedbackId);
  }
}
