package com.thewings.orci.notation;

import com.thewings.orci.common.web.ApiPaths;
import com.thewings.orci.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Musical element reads, {@code /api/v1/score-versions/{versionId}/music-elements} and {@code
 * /api/v1/music-elements/{elementId}} (specification §5.12).
 */
@Tag(name = "마디/요소/필기/반주")
@RestController
@RequestMapping(ApiPaths.V1)
public class MusicElementController {

  private final MusicElementService elementService;

  MusicElementController(MusicElementService elementService) {
    this.elementService = elementService;
  }

  /**
   * {@code listMusicElements} ({@code VERSION_VIEWER(v)}): lists all elements of a score version.
   */
  @GetMapping("/score-versions/{versionId}/music-elements")
  public List<MusicElementResponse> listMusicElements(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID versionId,
      @RequestParam(required = false) UUID scorePartId) {
    return elementService.listMusicElements(caller.userId(), versionId, scorePartId);
  }

  /** {@code getMusicElement} ({@code VERSION_VIEWER(v)}): returns one musical element. */
  @GetMapping("/music-elements/{elementId}")
  public MusicElementResponse getMusicElement(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID elementId) {
    return elementService.getMusicElement(caller.userId(), elementId);
  }
}
