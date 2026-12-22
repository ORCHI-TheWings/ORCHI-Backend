package com.thewings.orchi.score;

import com.thewings.orchi.common.web.ApiPaths;
import com.thewings.orchi.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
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
 * Part operations, {@code /api/v1/score-parts} and the parts of a score (specification §5.7). A
 * part cannot be deleted.
 */
@Tag(name = "악보")
@RestController
@RequestMapping(ApiPaths.V1)
public class ScorePartController {

  private final ScorePartService scorePartService;

  ScorePartController(ScorePartService scorePartService) {
    this.scorePartService = scorePartService;
  }

  /** {@code listScoreParts} ({@code VIEWER(소유 그룹) ∨ HISTORY}): every part, as an array. */
  @GetMapping("/scores/{scoreId}/score-parts")
  public List<ScorePartResponse> listScoreParts(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID scoreId) {
    return scorePartService.listScoreParts(caller.userId(), scoreId);
  }

  /** {@code createScorePart} ({@code MANAGER(소유 그룹)}): {@code addPart(part_name, instrument?)}. */
  @PostMapping("/scores/{scoreId}/score-parts")
  @ResponseStatus(HttpStatus.CREATED)
  public ResponseEntity<ScorePartResponse> createScorePart(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID scoreId,
      @Valid @RequestBody ScorePartCreateRequest request) {
    ScorePartResponse part = scorePartService.createScorePart(caller.userId(), scoreId, request);
    return ResponseEntity.created(
            ApiPaths.location("/score-parts/{scorePartId}", part.scorePartId()))
        .body(part);
  }

  /** {@code getScorePart} ({@code VIEWER(소유 그룹) ∨ HISTORY}). */
  @GetMapping("/score-parts/{scorePartId}")
  public ScorePartResponse getScorePart(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID scorePartId) {
    return scorePartService.getScorePart(caller.userId(), scorePartId);
  }

  /** {@code updateScorePart} ({@code MANAGER(소유 그룹)}): changes the part name and instrument. */
  @PatchMapping("/score-parts/{scorePartId}")
  public ScorePartResponse updateScorePart(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID scorePartId,
      @Valid @RequestBody ScorePartUpdateRequest request) {
    return scorePartService.updateScorePart(caller.userId(), scorePartId, request);
  }
}
