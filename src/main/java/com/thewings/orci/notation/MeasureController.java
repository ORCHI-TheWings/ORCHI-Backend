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
 * Measure reads, {@code /api/v1/score-versions/{versionId}/measures} and {@code
 * /api/v1/measures/{measureId}} (specification §5.11).
 */
@Tag(name = "마디/요소/필기/반주")
@RestController
@RequestMapping(ApiPaths.V1)
public class MeasureController {

  private final MeasureService measureService;

  MeasureController(MeasureService measureService) {
    this.measureService = measureService;
  }

  /** {@code listMeasures} ({@code VERSION_VIEWER(v)}): lists measures of a score version. */
  @GetMapping("/score-versions/{versionId}/measures")
  public List<MeasureResponse> listMeasures(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID versionId,
      @RequestParam(required = false) UUID scorePartId) {
    return measureService.listMeasures(caller.userId(), versionId, scorePartId);
  }

  /** {@code getMeasure} ({@code VERSION_VIEWER(v)}): returns one measure. */
  @GetMapping("/measures/{measureId}")
  public MeasureResponse getMeasure(
      @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser caller,
      @PathVariable UUID measureId) {
    return measureService.getMeasure(caller.userId(), measureId);
  }
}
