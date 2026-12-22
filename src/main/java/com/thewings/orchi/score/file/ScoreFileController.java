package com.thewings.orchi.score.file;

import com.thewings.orchi.common.web.ApiPaths;
import com.thewings.orchi.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Score file operations, {@code /api/v1/score-files} and the file sub-resources of a version
 * (specification §5.9).
 */
@Tag(name = "악보")
@RestController
@RequestMapping(ApiPaths.V1)
public class ScoreFileController {

  private final ScoreFileService fileService;

  ScoreFileController(ScoreFileService fileService) {
    this.fileService = fileService;
  }

  /** {@code listScoreFiles} ({@code VERSION_VIEWER(v)}): all original files, ordered by page. */
  @GetMapping("/score-versions/{versionId}/score-files")
  public List<ScoreFileResponse> listScoreFiles(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID versionId) {
    return fileService.listScoreFiles(caller.userId(), versionId);
  }

  /**
   * {@code createScoreFileUploadUrls} ({@code AUTHOR(v)}): issues presigned PUT URLs within the
   * configured upload limits.
   */
  @PostMapping("/score-versions/{versionId}/score-files/upload-urls")
  public List<ScoreFileUploadUrlResponse> createScoreFileUploadUrls(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID versionId,
      @NotEmpty @ContiguousFileOrders @RequestBody
          List<@Valid ScoreFileUploadUrlRequestItem> request) {
    return fileService.createScoreFileUploadUrls(caller.userId(), versionId, request);
  }

  /**
   * {@code createScoreFiles} ({@code AUTHOR(v)}): verifies uploaded files, copies them to immutable
   * keys, saves {@code ScoreFile} rows and queues one {@code RECOGNITION} job.
   */
  @PostMapping("/score-versions/{versionId}/score-files")
  @ResponseStatus(HttpStatus.CREATED)
  public List<ScoreFileResponse> createScoreFiles(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID versionId,
      @NotEmpty @ContiguousFileOrders @RequestBody
          List<@Valid ScoreFileCreateRequestItem> request) {
    return fileService.createScoreFiles(caller.userId(), versionId, request);
  }

  /**
   * {@code getScoreFile} ({@code VERSION_VIEWER(v)}): returns one file with a fresh download URL.
   */
  @GetMapping("/score-files/{fileId}")
  public ScoreFileResponse getScoreFile(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID fileId) {
    return fileService.getScoreFile(caller.userId(), fileId);
  }
}
