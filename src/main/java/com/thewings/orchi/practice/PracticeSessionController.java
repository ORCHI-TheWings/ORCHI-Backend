package com.thewings.orchi.practice;

import com.thewings.orchi.common.page.PageParams;
import com.thewings.orchi.common.web.ApiPaths;
import com.thewings.orchi.practice.PracticeSessionService.SessionCreateOutcome;
import com.thewings.orchi.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Practice session, statistics and report operations (specification §5.15 and §5.18). */
@Tag(name = "연습")
@RestController
@RequestMapping(ApiPaths.V1)
public class PracticeSessionController {

  private final PracticeSessionService sessionService;

  PracticeSessionController(PracticeSessionService sessionService) {
    this.sessionService = sessionService;
  }

  /** {@code listPracticeSessions} ({@code SELF}): paginated practice history of {@code userId}. */
  @GetMapping("/users/{userId}/practice-sessions")
  public PracticeSessionPage listPracticeSessions(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID userId,
      @Valid @ParameterObject PageParams paging) {
    return sessionService.listPracticeSessions(caller.userId(), userId, paging);
  }

  /**
   * {@code createPracticeSession} ({@code SELF ∧ VIEWER(소유 그룹)}): starts a session on a {@code
   * READY} active version or replays an identical idempotent request.
   */
  @PostMapping("/users/{userId}/practice-sessions")
  @ApiResponse(responseCode = "200", description = "같은 sessionId·같은 본문으로 이미 만든 세션")
  @ApiResponse(responseCode = "201", description = "생성됨 (IN_PROGRESS)")
  public ResponseEntity<PracticeSessionResponse> createPracticeSession(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID userId,
      @Valid @RequestBody PracticeSessionCreateRequest request) {
    SessionCreateOutcome outcome =
        sessionService.createPracticeSession(caller.userId(), userId, request);
    if (outcome.created()) {
      return ResponseEntity.created(
              ApiPaths.location("/practice-sessions/{sessionId}", outcome.session().sessionId()))
          .body(outcome.session());
    }
    return ResponseEntity.ok(outcome.session());
  }

  /**
   * {@code getPracticeStats} ({@code SELF}): total and daily credited practice time in {@code
   * User.timezone}.
   */
  @GetMapping("/users/{userId}/practice-stats")
  public PracticeStatsResponse getPracticeStats(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID userId,
      @Valid @ParameterObject PracticeStatsParams params) {
    return sessionService.getPracticeStats(caller.userId(), userId, params.from(), params.to());
  }

  /**
   * {@code getLifetimePracticeStats} ({@code SELF}): total lifetime credited practice time across
   * all sessions of {@code userId}.
   */
  @GetMapping("/users/{userId}/practice-stats/lifetime")
  public LifetimePracticeStatsResponse getLifetimePracticeStats(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID userId) {
    return sessionService.getLifetimePracticeStats(caller.userId(), userId);
  }

  /** {@code getPracticeSession} ({@code SELF}): returns one practice session. */
  @GetMapping("/practice-sessions/{sessionId}")
  public PracticeSessionResponse getPracticeSession(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID sessionId) {
    return sessionService.getPracticeSession(caller.userId(), sessionId);
  }

  /**
   * {@code deletePracticeSession} ({@code SELF}): hard-deletes the session and its runs, feedbacks
   * and report.
   */
  @DeleteMapping("/practice-sessions/{sessionId}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void deletePracticeSession(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID sessionId) {
    sessionService.deletePracticeSession(caller.userId(), sessionId);
  }

  /**
   * {@code endPracticeSession} ({@code SELF}): closes the session, credits practice seconds and
   * generates the report when at least one run exists.
   */
  @PostMapping("/practice-sessions/{sessionId}/end")
  public PracticeSessionEndResultResponse endPracticeSession(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID sessionId,
      @Valid @RequestBody PracticeSessionEndRequest request) {
    return sessionService.endPracticeSession(caller.userId(), sessionId, request);
  }

  /** {@code getPracticeReport} ({@code SELF}): returns the session's report or {@code 404}. */
  @GetMapping("/practice-sessions/{sessionId}/practice-report")
  public PracticeReportResponse getPracticeReport(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID sessionId) {
    return sessionService.getPracticeReport(caller.userId(), sessionId);
  }
}
