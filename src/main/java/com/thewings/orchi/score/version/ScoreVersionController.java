package com.thewings.orchi.score.version;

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
 * Score version operations, {@code /api/v1/score-versions} and the version sub-resources of a score
 * (specification §5.6 and §5.8).
 */
@Tag(name = "악보")
@RestController
@RequestMapping(ApiPaths.V1)
public class ScoreVersionController {

  private final ScoreVersionService versionService;

  ScoreVersionController(ScoreVersionService versionService) {
    this.versionService = versionService;
  }

  /** {@code getActiveVersion} ({@code VIEWER(소유 그룹)}): the currently active version. */
  @GetMapping("/scores/{scoreId}/active-version")
  public ScoreVersionResponse getActiveVersion(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID scoreId) {
    return versionService.getActiveVersion(caller.userId(), scoreId);
  }

  /** {@code listScoreVersions} ({@code MANAGER(소유 그룹)}): version history, newest first. */
  @GetMapping("/scores/{scoreId}/score-versions")
  public ScoreVersionPage listScoreVersions(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID scoreId,
      @Valid @ParameterObject PageParams paging) {
    return versionService.listScoreVersions(caller.userId(), scoreId, paging);
  }

  /** {@code createScoreVersion} ({@code MANAGER(소유 그룹)}): creates a first or derived draft. */
  @PostMapping("/scores/{scoreId}/score-versions")
  @ResponseStatus(HttpStatus.CREATED)
  public ResponseEntity<ScoreVersionResponse> createScoreVersion(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID scoreId,
      @Valid @RequestBody ScoreVersionCreateRequest request) {
    ScoreVersionResponse created =
        versionService.createScoreVersion(caller.userId(), scoreId, request);
    return ResponseEntity.created(
            ApiPaths.location("/score-versions/{versionId}", created.versionId()))
        .body(created);
  }

  /** {@code getScoreVersion} ({@code VERSION_VIEWER(v)}). */
  @GetMapping("/score-versions/{versionId}")
  public ScoreVersionResponse getScoreVersion(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID versionId) {
    return versionService.getScoreVersion(caller.userId(), versionId);
  }

  /** {@code updateScoreVersion} ({@code AUTHOR(v)}): edits {@code changeSummary} of a draft. */
  @PatchMapping("/score-versions/{versionId}")
  public ScoreVersionResponse updateScoreVersion(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID versionId,
      @Valid @RequestBody ScoreVersionUpdateRequest request) {
    return versionService.updateScoreVersion(caller.userId(), versionId, request);
  }

  /** {@code publishScoreVersion} ({@code MANAGER(소유 그룹)}): activates a draft. */
  @PostMapping("/score-versions/{versionId}/publish")
  public ScoreVersionResponse publishScoreVersion(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID versionId) {
    return versionService.publishScoreVersion(caller.userId(), versionId);
  }

  /** {@code discardScoreVersion} ({@code AUTHOR(v) ∨ ABOVE_AUTHOR(v)}): discards a draft. */
  @PostMapping("/score-versions/{versionId}/discard")
  public ScoreVersionResponse discardScoreVersion(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID versionId) {
    return versionService.discardScoreVersion(caller.userId(), versionId);
  }
}
