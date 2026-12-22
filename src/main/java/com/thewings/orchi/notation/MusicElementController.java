package com.thewings.orchi.notation;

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
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Musical element operations, {@code /api/v1/score-versions/{versionId}/music-elements}, {@code
 * /api/v1/measures/{measureId}/music-elements} and {@code /api/v1/music-elements/{elementId}}
 * (specification §5.12).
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

  /** {@code createMusicElement} ({@code AUTHOR(v)}): adds a {@code SYMBOL} element to a measure. */
  @PostMapping("/measures/{measureId}/music-elements")
  @ResponseStatus(HttpStatus.CREATED)
  public ResponseEntity<MusicElementResponse> createMusicElement(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID measureId,
      @Valid @RequestBody MusicElementCreateRequest request) {
    MusicElementResponse created =
        elementService.createMusicElement(caller.userId(), measureId, request);
    return ResponseEntity.created(
            ApiPaths.location("/music-elements/{elementId}", created.elementId()))
        .body(created);
  }

  /** {@code getMusicElement} ({@code VERSION_VIEWER(v)}): returns one musical element. */
  @GetMapping("/music-elements/{elementId}")
  public MusicElementResponse getMusicElement(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID elementId) {
    return elementService.getMusicElement(caller.userId(), elementId);
  }

  /** {@code updateMusicElement} ({@code AUTHOR(v)}): corrects an element on a draft version. */
  @PatchMapping("/music-elements/{elementId}")
  public MusicElementResponse updateMusicElement(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID elementId,
      @Valid @RequestBody MusicElementUpdateRequest request) {
    return elementService.updateMusicElement(caller.userId(), elementId, request);
  }

  /** {@code deleteMusicElement} ({@code AUTHOR(v)}): deletes a {@code SYMBOL} element. */
  @DeleteMapping("/music-elements/{elementId}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void deleteMusicElement(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID elementId) {
    elementService.deleteMusicElement(caller.userId(), elementId);
  }
}
