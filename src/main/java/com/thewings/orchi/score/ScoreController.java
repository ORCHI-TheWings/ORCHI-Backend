package com.thewings.orchi.score;

import com.thewings.orchi.common.page.PageParams;
import com.thewings.orchi.common.web.ApiPaths;
import com.thewings.orchi.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Score operations, {@code /api/v1/scores} and its lists (specification §5.6). A score cannot be
 * deleted.
 */
@Tag(name = "악보")
@RestController
@RequestMapping(ApiPaths.V1)
public class ScoreController {

  private final ScoreService scoreService;

  ScoreController(ScoreService scoreService) {
    this.scoreService = scoreService;
  }

  /** {@code listGroupScores} ({@code VIEWER(g)}): the group's scores, newest first. */
  @GetMapping("/part-groups/{groupId}/scores")
  public ScorePage listGroupScores(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID groupId,
      @Valid @ParameterObject PageParams paging) {
    return scoreService.listGroupScores(caller.userId(), groupId, paging);
  }

  /**
   * {@code createScore} ({@code MANAGER(g)}): a full score of the top group only by the conductor.
   */
  @PostMapping("/part-groups/{groupId}/scores")
  @ResponseStatus(HttpStatus.CREATED)
  public ResponseEntity<ScoreResponse> createScore(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID groupId,
      @Valid @RequestBody ScoreCreateRequest request) {
    ScoreResponse score = scoreService.createScore(caller.userId(), groupId, request);
    return ResponseEntity.created(ApiPaths.location("/scores/{scoreId}", score.scoreId()))
        .body(score);
  }

  /**
   * {@code listUserScores} ({@code SELF}): the home list, the scores of every group the caller may
   * see, newest first.
   */
  @GetMapping("/users/{userId}/scores")
  public UserScoreItemPage listUserScores(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID userId,
      @Valid @ParameterObject PageParams paging) {
    return scoreService.listUserScores(caller.userId(), userId, paging);
  }

  /** {@code getScore} ({@code VIEWER(소유 그룹) ∨ HISTORY}). */
  @GetMapping("/scores/{scoreId}")
  public ScoreResponse getScore(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID scoreId) {
    return scoreService.getScore(caller.userId(), scoreId);
  }

  /** {@code updateScore} ({@code MANAGER(소유 그룹)}): changes the title and song title. */
  @PatchMapping("/scores/{scoreId}")
  public ScoreResponse updateScore(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID scoreId,
      @Valid @RequestBody ScoreUpdateRequest request) {
    return scoreService.updateScore(caller.userId(), scoreId, request);
  }
}
