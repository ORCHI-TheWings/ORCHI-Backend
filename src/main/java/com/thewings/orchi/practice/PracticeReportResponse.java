package com.thewings.orchi.practice;

import com.thewings.orchi.common.json.JsonPayloads;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Map;
import java.util.UUID;

/**
 * Schema {@code PracticeReport}: summary generated inside the session-end transaction.
 *
 * @param reportId report identifier
 * @param sessionId summarized session identifier
 * @param coveragePayload evaluated and unevaluated measures payload (v1)
 * @param summaryPayload per-metric judgment counts and average confidence payload (v1)
 * @param problemRanges contiguous problem measure ranges payload (v1)
 */
@Schema(name = "PracticeReport")
public record PracticeReportResponse(
    UUID reportId,
    UUID sessionId,
    Map<String, Object> coveragePayload,
    Map<String, Object> summaryPayload,
    Map<String, Object> problemRanges) {

  /** Maps a persisted {@link PracticeReport} entity to its API response. */
  public static PracticeReportResponse of(PracticeReport report, JsonPayloads jsonPayloads) {
    return new PracticeReportResponse(
        report.getId(),
        report.getSessionId(),
        jsonPayloads.read(report.getCoveragePayload()),
        jsonPayloads.read(report.getSummaryPayload()),
        jsonPayloads.read(report.getProblemRanges()));
  }
}
