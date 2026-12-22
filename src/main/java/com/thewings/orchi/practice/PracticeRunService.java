package com.thewings.orchi.practice;

import com.thewings.orchi.common.error.ApiErrorCode;
import com.thewings.orchi.common.error.DatabaseConstraints;
import com.thewings.orchi.common.error.DomainException;
import com.thewings.orchi.common.error.HttpProblem;
import com.thewings.orchi.common.json.JsonPayloads;
import com.thewings.orchi.notation.Measure;
import com.thewings.orchi.notation.MeasureRepository;
import com.thewings.orchi.notation.MusicElement;
import com.thewings.orchi.notation.MusicElementRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Practice run and comprehensive feedback operations (specification §5.16 and §5.17).
 *
 * <p>Run creation acquires an exclusive row lock on the owning {@link PracticeSession} (Contracts
 * C5) so concurrent run submissions and session closing cannot race.
 */
@Service
public class PracticeRunService {

  private static final String RUN_UNIQUE_CONSTRAINT = "uk_practice_run_session_number";

  private final PracticeSessionRepository sessions;
  private final PracticeRunRepository runs;
  private final ComprehensiveFeedbackRepository feedbacks;
  private final MeasureRepository measures;
  private final MusicElementRepository elements;
  private final PracticeClockPolicy clockPolicy;
  private final RequestFingerprints fingerprints;
  private final JsonPayloads jsonPayloads;

  PracticeRunService(
      PracticeSessionRepository sessions,
      PracticeRunRepository runs,
      ComprehensiveFeedbackRepository feedbacks,
      MeasureRepository measures,
      MusicElementRepository elements,
      PracticeClockPolicy clockPolicy,
      RequestFingerprints fingerprints,
      JsonPayloads jsonPayloads) {
    this.sessions = sessions;
    this.runs = runs;
    this.feedbacks = feedbacks;
    this.measures = measures;
    this.elements = elements;
    this.clockPolicy = clockPolicy;
    this.fingerprints = fingerprints;
    this.jsonPayloads = jsonPayloads;
  }

  /**
   * Outcome of {@link #createPracticeRun}: the run response and whether a new row was created
   * ({@code true} → {@code 201 Created}, {@code false} → {@code 200 OK} idempotent replay).
   */
  public record RunCreateOutcome(PracticeRunResponse run, boolean created) {}

  /** Lists all runs of a session owned by {@code callerId}, ordered by {@code runNumber}. */
  @Transactional(readOnly = true)
  public List<PracticeRunResponse> listPracticeRuns(UUID callerId, UUID sessionId) {
    requireOwnedSession(callerId, sessionId);
    return runs.findBySessionIdOrderByRunNumberAscIdAsc(sessionId).stream()
        .map(run -> PracticeRunResponse.of(run, jsonPayloads))
        .toList();
  }

  /**
   * Stores a finished run and its comprehensive feedbacks, or replays an identical idempotent
   * request for {@code (sessionId, runNumber)} ({@code SELF}).
   *
   * <p>Idempotency is checked before the session status check: a matching fingerprint returns
   * {@code 200} with the stored run, and a differing fingerprint fails with {@code 409
   * RUN_CONFLICT}. A new run on a closed session fails with {@code 409 SESSION_CLOSED}.
   */
  @Transactional
  public RunCreateOutcome createPracticeRun(
      UUID callerId, UUID sessionId, PracticeRunCreateRequest request) {
    PracticeSession session =
        sessions
            .findByIdForUpdate(sessionId)
            .orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
    if (!session.getUserId().equals(callerId)) {
      throw new DomainException(HttpProblem.NOT_FOUND);
    }

    String fingerprint = fingerprints.forRun(sessionId, request);
    Optional<PracticeRun> existing =
        runs.findBySessionIdAndRunNumber(sessionId, request.runNumber());
    if (existing.isPresent()) {
      if (!existing.get().getRequestFingerprint().equals(fingerprint)) {
        throw new DomainException(ApiErrorCode.RUN_CONFLICT);
      }
      return new RunCreateOutcome(PracticeRunResponse.of(existing.get(), jsonPayloads), false);
    }

    if (!session.isInProgress()) {
      throw new DomainException(ApiErrorCode.SESSION_CLOSED);
    }

    Instant runStartedAt = PracticeClockPolicy.truncateToMicros(request.startedAt());
    Instant runEndedAt = PracticeClockPolicy.truncateToMicros(request.endedAt());
    clockPolicy.validateRun(session.getStartedAt(), runStartedAt, runEndedAt);

    validateFeedbackReferences(
        session.getVersionId(), session.getScorePartId(), request.comprehensiveFeedbacks());

    PracticeRun run =
        new PracticeRun(
            sessionId,
            request.runNumber(),
            jsonPayloads.write(request.rangeSnapshot()),
            runStartedAt,
            runEndedAt,
            fingerprint);
    try {
      runs.saveAndFlush(run);
    } catch (DataIntegrityViolationException exception) {
      if (DatabaseConstraints.violated(exception, RUN_UNIQUE_CONSTRAINT)) {
        throw new DomainException(ApiErrorCode.RUN_CONFLICT);
      }
      throw exception;
    }

    if (!request.comprehensiveFeedbacks().isEmpty()) {
      List<ComprehensiveFeedback> toSave = new ArrayList<>(request.comprehensiveFeedbacks().size());
      for (ComprehensiveFeedbackCreateRequest item : request.comprehensiveFeedbacks()) {
        toSave.add(
            new ComprehensiveFeedback(
                run.getId(),
                item.measureId(),
                item.elementId(),
                item.metricType(),
                jsonPayloads.write(item.basisSnapshot()),
                jsonPayloads.write(item.observationPayload()),
                item.judgmentStatus(),
                item.confidence(),
                item.analyzerVersion()));
      }
      feedbacks.saveAllAndFlush(toSave);
    }

    return new RunCreateOutcome(PracticeRunResponse.of(run, jsonPayloads), true);
  }

  /** Returns one practice run owned by {@code callerId} ({@code SELF}). */
  @Transactional(readOnly = true)
  public PracticeRunResponse getPracticeRun(UUID callerId, UUID runId) {
    PracticeRun run = findOwnedRun(callerId, runId);
    return PracticeRunResponse.of(run, jsonPayloads);
  }

  /** Lists all comprehensive feedbacks of a run owned by {@code callerId} ({@code SELF}). */
  @Transactional(readOnly = true)
  public List<ComprehensiveFeedbackResponse> listComprehensiveFeedbacks(UUID callerId, UUID runId) {
    findOwnedRun(callerId, runId);
    return feedbacks.findByRunIdOrderByIdAsc(runId).stream()
        .map(feedback -> ComprehensiveFeedbackResponse.of(feedback, jsonPayloads))
        .toList();
  }

  /** Returns one comprehensive feedback owned by {@code callerId} ({@code SELF}). */
  @Transactional(readOnly = true)
  public ComprehensiveFeedbackResponse getComprehensiveFeedback(UUID callerId, UUID feedbackId) {
    ComprehensiveFeedback feedback =
        feedbacks
            .findById(feedbackId)
            .orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
    findOwnedRun(callerId, feedback.getRunId());
    return ComprehensiveFeedbackResponse.of(feedback, jsonPayloads);
  }

  private void validateFeedbackReferences(
      UUID versionId, UUID scorePartId, List<ComprehensiveFeedbackCreateRequest> items) {
    if (items.isEmpty()) {
      return;
    }
    Set<UUID> measureIds = new HashSet<>();
    Set<UUID> elementIds = new HashSet<>();
    for (ComprehensiveFeedbackCreateRequest item : items) {
      measureIds.add(item.measureId());
      if (item.elementId() != null) {
        elementIds.add(item.elementId());
      }
    }

    Map<UUID, Measure> measuresById = new HashMap<>();
    for (Measure measure : measures.findAllById(measureIds)) {
      measuresById.put(measure.getId(), measure);
    }

    Map<UUID, MusicElement> elementsById = new HashMap<>();
    if (!elementIds.isEmpty()) {
      for (MusicElement element : elements.findAllById(elementIds)) {
        elementsById.put(element.getId(), element);
      }
    }

    for (ComprehensiveFeedbackCreateRequest item : items) {
      Measure measure = measuresById.get(item.measureId());
      if (measure == null
          || !measure.getVersionId().equals(versionId)
          || !measure.getScorePartId().equals(scorePartId)) {
        throw new DomainException(ApiErrorCode.INVALID_REFERENCE);
      }
      if (item.elementId() != null) {
        MusicElement element = elementsById.get(item.elementId());
        if (element == null || !element.getMeasureId().equals(item.measureId())) {
          throw new DomainException(ApiErrorCode.INVALID_REFERENCE);
        }
      }
    }
  }

  private void requireOwnedSession(UUID callerId, UUID sessionId) {
    PracticeSession session =
        sessions.findById(sessionId).orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
    if (!session.getUserId().equals(callerId)) {
      throw new DomainException(HttpProblem.NOT_FOUND);
    }
  }

  private PracticeRun findOwnedRun(UUID callerId, UUID runId) {
    PracticeRun run =
        runs.findById(runId).orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
    requireOwnedSession(callerId, run.getSessionId());
    return run;
  }
}
