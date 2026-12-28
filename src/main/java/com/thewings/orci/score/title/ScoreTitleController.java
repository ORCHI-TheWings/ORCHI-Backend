package com.thewings.orci.score.title;

import com.thewings.orci.common.web.ApiPaths;
import com.thewings.orci.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Title recognition before a score is created (specification §5.6 제목 인식). */
@Tag(name = "악보")
@RestController
@RequestMapping(ApiPaths.V1)
public class ScoreTitleController {

  private final ScoreTitleService scoreTitleService;

  ScoreTitleController(ScoreTitleService scoreTitleService) {
    this.scoreTitleService = scoreTitleService;
  }

  /**
   * {@code recognizeScoreTitle} ({@code MANAGER(g)}): reads the title on the first page image of a
   * score. The body is the image itself, JPEG or PNG; any other content type is {@code 415}.
   */
  @PostMapping(
      path = "/part-groups/{groupId}/scores/recognize-title",
      consumes = {MediaType.IMAGE_JPEG_VALUE, MediaType.IMAGE_PNG_VALUE})
  @RequestBody(
      required = true,
      content = {
        @Content(
            mediaType = MediaType.IMAGE_JPEG_VALUE,
            schema = @Schema(type = "string", format = "binary")),
        @Content(
            mediaType = MediaType.IMAGE_PNG_VALUE,
            schema = @Schema(type = "string", format = "binary"))
      })
  public ScoreTitleRecognitionResponse recognizeScoreTitle(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID groupId,
      @Parameter(hidden = true) @RequestHeader(name = "Content-Type") MediaType contentType,
      @Parameter(hidden = true) HttpServletRequest request)
      throws IOException {
    return scoreTitleService.recognize(
        caller.userId(),
        groupId,
        request.getInputStream(),
        request.getContentLengthLong(),
        contentType.getType() + "/" + contentType.getSubtype());
  }
}
