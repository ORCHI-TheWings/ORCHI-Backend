package com.thewings.orchi.practice;

import com.thewings.orchi.common.json.JsonPayloads;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Map;
import java.util.UUID;

/**
 * Schema {@code ComprehensiveFeedback}: immutable analyzer result for one measure (and optionally
 * one element) in a run.
 *
 * @param feedbackId feedback identifier
 * @param runId owning practice run
 * @param measureId evaluated measure
 * @param elementId evaluated element, or {@code null}
 * @param metricType UPPER_SNAKE metric name
 * @param basisSnapshot evaluation criteria JSON object
 * @param observationPayload analyzer observation JSON object
 * @param judgmentStatus analyzer judgment
 * @param confidence confidence value
 * @param analyzerVersion client analyzer algorithm version
 */
@Schema(name = "ComprehensiveFeedback")
public record ComprehensiveFeedbackResponse(
    UUID feedbackId,
    UUID runId,
    UUID measureId,
    UUID elementId,
    String metricType,
    Map<String, Object> basisSnapshot,
    Map<String, Object> observationPayload,
    JudgmentStatus judgmentStatus,
    double confidence,
    String analyzerVersion) {

  /** Maps a persisted {@link ComprehensiveFeedback} entity to its API response. */
  public static ComprehensiveFeedbackResponse of(
      ComprehensiveFeedback feedback, JsonPayloads jsonPayloads) {
    return new ComprehensiveFeedbackResponse(
        feedback.getId(),
        feedback.getRunId(),
        feedback.getMeasureId(),
        feedback.getElementId(),
        feedback.getMetricType(),
        jsonPayloads.read(feedback.getBasisSnapshot()),
        jsonPayloads.read(feedback.getObservationPayload()),
        feedback.getJudgmentStatus(),
        feedback.getConfidence(),
        feedback.getAnalyzerVersion());
  }
}
