package com.thewings.orci.practice;

import com.thewings.orci.common.json.JsonPayloads;
import com.thewings.orci.notation.Measure;
import com.thewings.orci.notation.MeasureRepository;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Generates {@link PracticeReport} v1 payloads inside the session-end transaction (Contracts C10
 * SG9).
 *
 * <p>Every payload carries {@code schemaVersion: 1}:
 *
 * <ul>
 *   <li>{@code coveragePayload}: {@code {schemaVersion: 1, evaluatedMeasureIds,
 *       unevaluatedMeasureIds}}
 *   <li>{@code summaryPayload}: {@code {schemaVersion: 1, byMetricType: {<metricType>:
 *       {<judgmentStatus>: count}}, averageConfidence}}
 *   <li>{@code problemRanges}: {@code {schemaVersion: 1, ranges: [{fromMeasureId, toMeasureId}]}} —
 *       contiguous runs of measures having {@code OUT_OF_RANGE} or {@code MISSED} feedback in
 *       {@code playOrder} order.
 * </ul>
 */
@Component
public class PracticeReportGenerator {

  /** Schema version written to all three report JSON payloads (SG9). */
  public static final int SCHEMA_VERSION = 1;

  private static final Comparator<Measure> PLAY_ORDER =
      Comparator.comparingInt(Measure::getPlayOrder).thenComparing(Measure::getId);

  private final MeasureRepository measures;
  private final JsonPayloads jsonPayloads;

  PracticeReportGenerator(MeasureRepository measures, JsonPayloads jsonPayloads) {
    this.measures = measures;
    this.jsonPayloads = jsonPayloads;
  }

  /**
   * Builds a new {@link PracticeReport} summarizing {@code session} and all {@code feedbacks}
   * across its runs.
   */
  public PracticeReport generate(PracticeSession session, List<ComprehensiveFeedback> feedbacks) {
    List<Measure> partMeasures =
        measures.findByVersionIdAndScorePartIdOrderByPlayOrderAscIdAsc(
            session.getVersionId(), session.getScorePartId());

    Map<UUID, Measure> knownMeasures = new HashMap<>();
    for (Measure measure : partMeasures) {
      knownMeasures.put(measure.getId(), measure);
    }

    Set<UUID> evaluatedIds = new HashSet<>();
    Set<UUID> problemIds = new HashSet<>();
    Set<UUID> extraMeasureIds = new HashSet<>();
    for (ComprehensiveFeedback feedback : feedbacks) {
      UUID measureId = feedback.getMeasureId();
      if (!knownMeasures.containsKey(measureId)) {
        extraMeasureIds.add(measureId);
      }
      if (isEvaluated(feedback.getJudgmentStatus())) {
        evaluatedIds.add(measureId);
      }
      if (isProblem(feedback.getJudgmentStatus())) {
        problemIds.add(measureId);
      }
    }

    if (!extraMeasureIds.isEmpty()) {
      for (Measure extra : measures.findAllById(extraMeasureIds)) {
        knownMeasures.put(extra.getId(), extra);
      }
    }

    List<Measure> orderedScope = buildOrderedScope(partMeasures, knownMeasures, evaluatedIds);
    Map<String, Object> coverage = buildCoveragePayload(orderedScope, evaluatedIds);
    Map<String, Object> summary = buildSummaryPayload(feedbacks);
    Map<String, Object> problemRanges = buildProblemRanges(orderedScope, problemIds);

    return new PracticeReport(
        session.getId(),
        jsonPayloads.write(coverage),
        jsonPayloads.write(summary),
        jsonPayloads.write(problemRanges));
  }

  private List<Measure> buildOrderedScope(
      List<Measure> partMeasures, Map<UUID, Measure> knownMeasures, Set<UUID> evaluatedIds) {
    Map<UUID, Measure> scopeById = new HashMap<>();
    for (Measure measure : partMeasures) {
      if (!measure.isExcluded() || evaluatedIds.contains(measure.getId())) {
        scopeById.put(measure.getId(), measure);
      }
    }
    for (UUID measureId : evaluatedIds) {
      Measure measure = knownMeasures.get(measureId);
      if (measure != null) {
        scopeById.putIfAbsent(measureId, measure);
      }
    }
    List<Measure> ordered = new ArrayList<>(scopeById.values());
    ordered.sort(PLAY_ORDER);
    return ordered;
  }

  private Map<String, Object> buildCoveragePayload(
      List<Measure> orderedScope, Set<UUID> evaluatedIds) {
    List<String> evaluated = new ArrayList<>();
    List<String> unevaluated = new ArrayList<>();
    for (Measure measure : orderedScope) {
      if (evaluatedIds.contains(measure.getId())) {
        evaluated.add(measure.getId().toString());
      } else {
        unevaluated.add(measure.getId().toString());
      }
    }
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("schemaVersion", SCHEMA_VERSION);
    payload.put("evaluatedMeasureIds", evaluated);
    payload.put("unevaluatedMeasureIds", unevaluated);
    return payload;
  }

  private Map<String, Object> buildSummaryPayload(List<ComprehensiveFeedback> feedbacks) {
    Map<String, Map<String, Long>> byMetricType = new TreeMap<>();
    double confidenceSum = 0.0;
    for (ComprehensiveFeedback feedback : feedbacks) {
      byMetricType
          .computeIfAbsent(feedback.getMetricType(), ignored -> new TreeMap<>())
          .merge(feedback.getJudgmentStatus().name(), 1L, Long::sum);
      confidenceSum += feedback.getConfidence();
    }
    Double averageConfidence = feedbacks.isEmpty() ? null : confidenceSum / feedbacks.size();

    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("schemaVersion", SCHEMA_VERSION);
    payload.put("byMetricType", byMetricType);
    payload.put("averageConfidence", averageConfidence);
    return payload;
  }

  private Map<String, Object> buildProblemRanges(List<Measure> orderedScope, Set<UUID> problemIds) {
    List<Map<String, Object>> ranges = new ArrayList<>();
    UUID rangeStart = null;
    UUID rangeEnd = null;
    for (Measure measure : orderedScope) {
      if (problemIds.contains(measure.getId())) {
        if (rangeStart == null) {
          rangeStart = measure.getId();
        }
        rangeEnd = measure.getId();
      } else if (rangeStart != null) {
        ranges.add(rangeEntry(rangeStart, rangeEnd));
        rangeStart = null;
        rangeEnd = null;
      }
    }
    if (rangeStart != null) {
      ranges.add(rangeEntry(rangeStart, rangeEnd));
    }

    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("schemaVersion", SCHEMA_VERSION);
    payload.put("ranges", ranges);
    return payload;
  }

  private static Map<String, Object> rangeEntry(UUID fromMeasureId, UUID toMeasureId) {
    Map<String, Object> entry = new LinkedHashMap<>();
    entry.put("fromMeasureId", fromMeasureId.toString());
    entry.put("toMeasureId", toMeasureId.toString());
    return entry;
  }

  private static boolean isEvaluated(JudgmentStatus status) {
    return status == JudgmentStatus.WITHIN
        || status == JudgmentStatus.OUT_OF_RANGE
        || status == JudgmentStatus.MISSED;
  }

  private static boolean isProblem(JudgmentStatus status) {
    return status == JudgmentStatus.OUT_OF_RANGE || status == JudgmentStatus.MISSED;
  }
}
