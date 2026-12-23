package com.thewings.orci.practice;

import com.thewings.orci.common.json.JsonPayloads;
import com.thewings.orci.notation.Measure;
import com.thewings.orci.notation.MeasureRepository;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Builds {@link PracticeSessionResponse}s, adding the result summary of each session's report and
 * the display numbers of its practice range.
 *
 * <p>However many sessions are assembled together, at most one report query and one measure query
 * run. A report created earlier in the current transaction must be flushed first.
 */
@Component
public class PracticeSessionAssembler {

  private final PracticeReportRepository reports;
  private final MeasureRepository measures;
  private final JsonPayloads jsonPayloads;

  PracticeSessionAssembler(
      PracticeReportRepository reports, MeasureRepository measures, JsonPayloads jsonPayloads) {
    this.reports = reports;
    this.measures = measures;
    this.jsonPayloads = jsonPayloads;
  }

  /** Returns the API response of {@code session}. */
  public PracticeSessionResponse assemble(PracticeSession session) {
    return assemble(List.of(session)).getFirst();
  }

  /** Returns the API responses of {@code sessions}, in the same order. */
  public List<PracticeSessionResponse> assemble(List<PracticeSession> sessions) {
    Map<UUID, PracticeResultSummaryResponse> summaries = loadSummaries(sessions);

    List<Map<String, Object>> rangeSnapshots = new ArrayList<>(sessions.size());
    List<MeasureRange> ranges = new ArrayList<>(sessions.size());
    for (PracticeSession session : sessions) {
      Map<String, Object> rangeSnapshot = jsonPayloads.read(session.getRangeSnapshot());
      rangeSnapshots.add(rangeSnapshot);
      ranges.add(MeasureRange.from(rangeSnapshot));
    }
    Map<UUID, Measure> measuresById = loadMeasures(ranges);

    List<PracticeSessionResponse> responses = new ArrayList<>(sessions.size());
    for (int i = 0; i < sessions.size(); i++) {
      PracticeSession session = sessions.get(i);
      responses.add(
          new PracticeSessionResponse(
              session.getId(),
              session.getUserId(),
              session.getVersionId(),
              session.getScorePartId(),
              rangeSnapshots.get(i),
              session.getBpm(),
              jsonPayloads.read(session.getJudgmentSnapshot()),
              jsonPayloads.read(session.getAccompanimentSnapshot()),
              session.getStartedAt(),
              session.getEndedAt(),
              session.getSessionStatus(),
              session.getCreditedSeconds(),
              summaries.get(session.getId()),
              displayNumbers(session, ranges.get(i), measuresById)));
    }
    return responses;
  }

  private Map<UUID, PracticeResultSummaryResponse> loadSummaries(List<PracticeSession> sessions) {
    // A report is created only when its session is closed.
    List<UUID> closedIds =
        sessions.stream()
            .filter(session -> !session.isInProgress())
            .map(PracticeSession::getId)
            .toList();
    Map<UUID, PracticeResultSummaryResponse> summaries = new HashMap<>();
    if (!closedIds.isEmpty()) {
      for (PracticeReportSummaryRow row : reports.findSummariesBySessionIdIn(closedIds)) {
        summaries.put(row.sessionId(), summarize(row));
      }
    }
    return summaries;
  }

  /** Returns the summary, or {@code null} for a report stored without a problem measure count. */
  private PracticeResultSummaryResponse summarize(PracticeReportSummaryRow row) {
    Map<String, Object> summary = jsonPayloads.read(row.summaryPayload());
    if (!(summary.get("problemMeasureCount") instanceof Number problemMeasureCount)) {
      return null;
    }

    Map<JudgmentStatus, Long> counts = new EnumMap<>(JudgmentStatus.class);
    for (Object metricCounts : ((Map<?, ?>) summary.get("byMetricType")).values()) {
      ((Map<?, ?>) metricCounts)
          .forEach(
              (status, count) ->
                  counts.merge(
                      JudgmentStatus.valueOf((String) status),
                      ((Number) count).longValue(),
                      Long::sum));
    }
    long within = counts.getOrDefault(JudgmentStatus.WITHIN, 0L);
    long outOfRange = counts.getOrDefault(JudgmentStatus.OUT_OF_RANGE, 0L);
    long missed = counts.getOrDefault(JudgmentStatus.MISSED, 0L);
    long evaluated = within + outOfRange + missed;
    Double accuracy = evaluated == 0L ? null : (double) within / evaluated;

    List<?> problemRanges = (List<?>) jsonPayloads.read(row.problemRanges()).get("ranges");
    return new PracticeResultSummaryResponse(
        accuracy,
        new JudgmentCountsResponse(
            within,
            outOfRange,
            missed,
            counts.getOrDefault(JudgmentStatus.DEFERRED, 0L),
            counts.getOrDefault(JudgmentStatus.UNSUPPORTED, 0L),
            counts.getOrDefault(JudgmentStatus.NOT_EVALUATED, 0L)),
        problemMeasureCount.intValue(),
        problemRanges.size());
  }

  private Map<UUID, Measure> loadMeasures(List<MeasureRange> ranges) {
    Set<UUID> measureIds = new HashSet<>();
    for (MeasureRange range : ranges) {
      if (range != null) {
        measureIds.add(range.startId());
        measureIds.add(range.endId());
      }
    }
    Map<UUID, Measure> measuresById = new HashMap<>();
    if (!measureIds.isEmpty()) {
      for (Measure measure : measures.findAllById(measureIds)) {
        measuresById.put(measure.getId(), measure);
      }
    }
    return measuresById;
  }

  private static RangeDisplayNumbersResponse displayNumbers(
      PracticeSession session, MeasureRange range, Map<UUID, Measure> measuresById) {
    if (range == null) {
      return null;
    }
    Measure start = measuresById.get(range.startId());
    Measure end = measuresById.get(range.endId());
    if (!belongsTo(session, start) || !belongsTo(session, end)) {
      return null;
    }
    return new RangeDisplayNumbersResponse(start.getDisplayNumber(), end.getDisplayNumber());
  }

  private static boolean belongsTo(PracticeSession session, Measure measure) {
    return measure != null
        && measure.getVersionId().equals(session.getVersionId())
        && measure.getScorePartId().equals(session.getScorePartId());
  }

  /** Measure identifiers read from a client-defined range snapshot. */
  private record MeasureRange(UUID startId, UUID endId) {

    /** Returns the range, or {@code null} unless both identifiers are UUID strings. */
    static MeasureRange from(Map<String, Object> rangeSnapshot) {
      UUID startId = parseUuid(rangeSnapshot.get("startMeasureId"));
      UUID endId = parseUuid(rangeSnapshot.get("endMeasureId"));
      return startId == null || endId == null ? null : new MeasureRange(startId, endId);
    }

    private static UUID parseUuid(Object value) {
      if (!(value instanceof String text)) {
        return null;
      }
      try {
        return UUID.fromString(text);
      } catch (IllegalArgumentException notUuid) {
        return null;
      }
    }
  }
}
