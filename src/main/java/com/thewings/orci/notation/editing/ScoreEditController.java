package com.thewings.orci.notation.editing;

import com.thewings.orci.common.web.ApiPaths;
import com.thewings.orci.score.version.ScoreVersionResponse;
import com.thewings.orci.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Score edit saving, {@code /api/v1/score-versions/{versionId}/save-edits} (§5.8). */
@Tag(name = "악보")
@RestController
@RequestMapping(ApiPaths.V1)
public class ScoreEditController {

  private final ScoreEditService scoreEditService;

  ScoreEditController(ScoreEditService scoreEditService) {
    this.scoreEditService = scoreEditService;
  }

  /** {@code saveScoreEdits} ({@code MANAGER(소유 그룹)}): saves edits as the active version. */
  @PostMapping("/score-versions/{versionId}/save-edits")
  public ScoreVersionResponse saveScoreEdits(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID versionId,
      @Valid @RequestBody ScoreEditSaveRequest request) {
    return scoreEditService.saveScoreEdits(caller.userId(), versionId, request);
  }
}
