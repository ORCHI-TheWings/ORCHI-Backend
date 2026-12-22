package com.thewings.orchi.notation.accompaniment;

import com.thewings.orchi.common.web.ApiPaths;
import com.thewings.orchi.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Accompaniment part read operations, {@code
 * /api/v1/score-versions/{versionId}/accompaniment-parts} and {@code
 * /api/v1/accompaniment-parts/{accompanimentId}} (specification §5.14).
 */
@Tag(name = "마디/요소/필기/반주")
@RestController
@RequestMapping(ApiPaths.V1)
public class AccompanimentPartController {

  private final AccompanimentPartService accompanimentPartService;

  AccompanimentPartController(AccompanimentPartService accompanimentPartService) {
    this.accompanimentPartService = accompanimentPartService;
  }

  /**
   * {@code listAccompanimentParts} ({@code VERSION_VIEWER(v)}): lists all accompaniment parts of a
   * score version.
   */
  @GetMapping("/score-versions/{versionId}/accompaniment-parts")
  public List<AccompanimentPartResponse> listAccompanimentParts(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID versionId) {
    return accompanimentPartService.listAccompanimentParts(caller.userId(), versionId);
  }

  /** {@code getAccompanimentPart} ({@code VERSION_VIEWER(v)}): returns one accompaniment part. */
  @GetMapping("/accompaniment-parts/{accompanimentId}")
  public AccompanimentPartResponse getAccompanimentPart(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID accompanimentId) {
    return accompanimentPartService.getAccompanimentPart(caller.userId(), accompanimentId);
  }
}
