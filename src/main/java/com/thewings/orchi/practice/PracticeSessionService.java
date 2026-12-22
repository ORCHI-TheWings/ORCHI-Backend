package com.thewings.orchi.practice;

import com.thewings.orchi.account.User;
import com.thewings.orchi.account.UserRepository;
import com.thewings.orchi.common.error.ApiErrorCode;
import com.thewings.orchi.common.error.DatabaseConstraints;
import com.thewings.orchi.common.error.DomainException;
import com.thewings.orchi.common.error.GlobalExceptionHandler.FieldErrorResponse;
import com.thewings.orchi.common.error.HttpProblem;
import com.thewings.orchi.common.error.ProblemCode;
import com.thewings.orchi.common.json.JsonPayloads;
import com.thewings.orchi.common.page.PageParams;
import com.thewings.orchi.org.access.OrgAccess;
import com.thewings.orchi.score.Readiness;
import com.thewings.orchi.score.Score;
import com.thewings.orchi.score.ScorePartRepository;
import com.thewings.orchi.score.ScoreRepository;
import com.thewings.orchi.score.ScoreVersion;
import com.thewings.orchi.score.ScoreVersionReadiness;
import com.thewings.orchi.score.ScoreVersionRepository;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Practice session, report and practice-time statistics operations (specification §5.15 and §5.18).
 *
 * <p>Personal results are visible only to their owner ({@code SELF}): requests to {@code
 * /users/{userId}/...} answer {@code 404} for an unknown user and {@code 403} for another existing
 * user; requests to {@code /practice-sessions/{sessionId}...} answer {@code 404} whenever the
 * session does not belong to the caller.
 */
@Service
public class PracticeSessionService {

  private static final String SESSION_PK_CONSTRAINT = "pk_practice_session";
  private static final int MAX_STATS_RANGE_DAYS = 365;
  private static final Sort NEWEST_FIRST =
      Sort.by(Sort.Order.desc("startedAt"), Sort.Order.desc("id"));
  private static final ProblemCode VALIDATION_PROBLEM =
      new ProblemCode() {
        private final URI aboutBlank = URI.create("about:blank");

        @Override
        public HttpStatus status() {
          return HttpStatus.BAD_REQUEST;
        }

        @Override
        public String title() {
          return HttpStatus.BAD_REQUEST.getReasonPhrase();
        }

        @Override
        public URI type() {
          return aboutBlank;
        }

        @Override
        public String code() {
          return null;
        }
      };

  private final PracticeSessionRepository sessions;
  private final PracticeRunRepository runs;
  private final ComprehensiveFeedbackRepository feedbacks;
  private final PracticeReportRepository reports;
  private final UserRepository users;
  private final ScoreVersionRepository scoreVersions;
  private final ScoreRepository scores;
  private final ScorePartRepository scoreParts;
  private final ScoreVersionReadiness versionReadiness;
  private final OrgAccess orgAccess;
  private final PracticeClockPolicy clockPolicy;
  private final RequestFingerprints fingerprints;
  private final PracticeReportGenerator reportGenerator;
  private final JsonPayloads jsonPayloads;
  private final TransactionTemplate writeTx;
  private final TransactionTemplate readTx;

  PracticeSessionService(
      PracticeSessionRepository sessions,
      PracticeRunRepository runs,
      ComprehensiveFeedbackRepository feedbacks,
      PracticeReportRepository reports,
      UserRepository users,
      ScoreVersionRepository scoreVersions,
      ScoreRepository scores,
      ScorePartRepository scoreParts,
      ScoreVersionReadiness versionReadiness,
      OrgAccess orgAccess,
      PracticeClockPolicy clockPolicy,
      RequestFingerprints fingerprints,
      PracticeReportGenerator reportGenerator,
      JsonPayloads jsonPayloads,
      PlatformTransactionManager transactionManager) {
    this.sessions = sessions;
    this.runs = runs;
    this.feedbacks = feedbacks;
    this.reports = reports;
    this.users = users;
    this.scoreVersions = scoreVersions;
    this.scores = scores;
    this.scoreParts = scoreParts;
    this.versionReadiness = versionReadiness;
    this.orgAccess = orgAccess;
    this.clockPolicy = clockPolicy;
    this.fingerprints = fingerprints;
    this.reportGenerator = reportGenerator;
    this.jsonPayloads = jsonPayloads;
    this.writeTx = new TransactionTemplate(transactionManager);
    this.readTx = new TransactionTemplate(transactionManager);
    this.readTx.setReadOnly(true);
    this.readTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
  }

  /**
   * Outcome of {@link #createPracticeSession}: the session response and whether a new row was
   * created ({@code true} → {@code 201 Created}, {@code false} → {@code 200 OK} idempotent replay).
   */
  public record SessionCreateOutcome(PracticeSessionResponse session, boolean created) {}

  /** Returns a page of the caller's own practice sessions, newest first ({@code SELF}). */
  @Transactional(readOnly = true)
  public PracticeSessionPage listPracticeSessions(UUID callerId, UUID userId, PageParams paging) {
    requireSelfUser(callerId, userId);
    Page<PracticeSessionResponse> page =
        sessions
            .findByUserId(userId, paging.toPageable(NEWEST_FIRST))
            .map(session -> PracticeSessionResponse.of(session, jsonPayloads));
    return PracticeSessionPage.of(page);
  }

  /**
   * Starts a practice session or replays an identical idempotent request ({@code SELF ∧ VIEWER(소유
   * 그룹)}).
   *
   * <p>Idempotency by {@code sessionId} is evaluated before version, readiness and clock checks: a
   * matching fingerprint returns {@code 200} with the stored session (even if already closed), and
   * a differing fingerprint (or another user's {@code sessionId}) fails with {@code 409
   * SESSION_ID_CONFLICT}.
   */
  public SessionCreateOutcome createPracticeSession(
      UUID callerId, UUID userId, PracticeSessionCreateRequest request) {
    String fingerprint = fingerprints.forSession(userId, request);
    try {
      return writeTx.execute(
          status -> createPracticeSessionInTx(callerId, userId, request, fingerprint));
    } catch (DataIntegrityViolationException exception) {
      if (DatabaseConstraints.violated(exception, SESSION_PK_CONSTRAINT)) {
        return readTx.execute(
            status -> {
              PracticeSession existing =
                  sessions
                      .findById(request.sessionId())
                      .orElseThrow(() -> new DomainException(ApiErrorCode.SESSION_ID_CONFLICT));
              return resolveExistingSession(existing, callerId, fingerprint);
            });
      }
      throw exception;
    }
  }

  /** Returns one practice session owned by {@code callerId} ({@code SELF}). */
  @Transactional(readOnly = true)
  public PracticeSessionResponse getPracticeSession(UUID callerId, UUID sessionId) {
    return PracticeSessionResponse.of(findOwnedSession(callerId, sessionId), jsonPayloads);
  }

  /**
   * Hard-deletes a practice session owned by {@code callerId} along with its runs, feedback and
   * report ({@code SELF}, E-9).
   */
  @Transactional
  public void deletePracticeSession(UUID callerId, UUID sessionId) {
    PracticeSession session = lockOwnedSession(callerId, sessionId);
    sessions.delete(session);
    sessions.flush();
  }

  /**
   * Closes an {@code IN_PROGRESS} session as {@code ENDED} or {@code ABORTED}, computes {@code
   * creditedSeconds}, and generates its {@link PracticeReport} in the same transaction when at
   * least one run exists ({@code SELF}). Calling {@code end} on an already closed session returns
   * the stored session and report unchanged.
   */
  @Transactional
  public PracticeSessionEndResultResponse endPracticeSession(
      UUID callerId, UUID sessionId, PracticeSessionEndRequest request) {
    PracticeSession session = lockOwnedSession(callerId, sessionId);
    if (!session.isInProgress()) {
      PracticeReportResponse existingReport =
          reports
              .findBySessionId(sessionId)
              .map(report -> PracticeReportResponse.of(report, jsonPayloads))
              .orElse(null);
      return new PracticeSessionEndResultResponse(
          PracticeSessionResponse.of(session, jsonPayloads), existingReport);
    }
    return closeLockedSession(session, request.status(), request.endedAt());
  }

  /**
   * Closes a single stale {@code IN_PROGRESS} session as {@code ABORTED} under a row lock,
   * crediting time up to the latest run's {@code endedAt} (0 if none) and generating a report when
   * runs exist (Contracts C5, E-12).
   *
   * @return {@code true} if the session was still {@code IN_PROGRESS} and has now been closed,
   *     {@code false} if it was already closed or deleted
   */
  @Transactional
  public boolean abortStaleSession(UUID sessionId) {
    Optional<PracticeSession> locked = sessions.findByIdForUpdate(sessionId);
    if (locked.isEmpty() || !locked.get().isInProgress()) {
      return false;
    }
    closeLockedSession(locked.get(), SessionStatus.ABORTED, null);
    return true;
  }

  /**
   * Aggregates credited practice seconds over {@code [from, to]} in {@code User.timezone},
   * attributing each session entirely to the local date of its {@code startedAt} ({@code SELF}).
   *
   * <p>Rejects requests with {@code 400} and {@code errors[]} when {@code from > to}, {@code from}
   * precedes the user's sign-up date in {@code User.timezone}, {@code to} is after today in {@code
   * User.timezone}, or {@code [from, to]} exceeds {@value #MAX_STATS_RANGE_DAYS} inclusive days.
   */
  @Transactional(readOnly = true)
  public PracticeStatsResponse getPracticeStats(
      UUID callerId, UUID userId, LocalDate from, LocalDate to) {
    requireSelfUser(callerId, userId);
    User user =
        users.findById(userId).orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
    ZoneId zone = ZoneId.of(user.getTimezone());
    LocalDate signUpDate = user.getStatusChangedAt().atZone(zone).toLocalDate();
    LocalDate today = clockPolicy.todayIn(zone);
    validateStatsRange(from, to, signUpDate, today);

    Instant rangeStart = from.atStartOfDay(zone).toInstant();
    Instant rangeEndExclusive = to.plusDays(1).atStartOfDay(zone).toInstant();

    List<PracticeStatRow> inRange =
        sessions.findStatsByUserIdAndStartedAtInRange(userId, rangeStart, rangeEndExclusive);

    Map<LocalDate, Long> byDate = new TreeMap<>();
    long totalSeconds = 0L;
    for (PracticeStatRow row : inRange) {
      long credited = row.creditedSeconds();
      if (credited <= 0L) {
        continue;
      }
      LocalDate startDate = row.startedAt().atZone(zone).toLocalDate();
      if (!startDate.isBefore(from) && !startDate.isAfter(to)) {
        byDate.merge(startDate, credited, Long::sum);
        totalSeconds += credited;
      }
    }

    List<PracticeStatsResponse.DailyEntry> daily =
        byDate.entrySet().stream()
            .map(entry -> new PracticeStatsResponse.DailyEntry(entry.getKey(), entry.getValue()))
            .toList();
    return new PracticeStatsResponse(totalSeconds, daily);
  }

  /**
   * Returns the lifetime sum of {@code creditedSeconds} across all sessions of {@code userId},
   * computed in SQL ({@code SELF}).
   */
  @Transactional(readOnly = true)
  public LifetimePracticeStatsResponse getLifetimePracticeStats(UUID callerId, UUID userId) {
    requireSelfUser(callerId, userId);
    return new LifetimePracticeStatsResponse(sessions.sumCreditedSecondsByUserId(userId));
  }

  /**
   * Returns the {@link PracticeReport} of a session owned by {@code callerId}, or {@code 404} when
   * the session is invisible or has no report ({@code SELF}).
   */
  @Transactional(readOnly = true)
  public PracticeReportResponse getPracticeReport(UUID callerId, UUID sessionId) {
    findOwnedSession(callerId, sessionId);
    PracticeReport report =
        reports
            .findBySessionId(sessionId)
            .orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
    return PracticeReportResponse.of(report, jsonPayloads);
  }

  private SessionCreateOutcome createPracticeSessionInTx(
      UUID callerId, UUID userId, PracticeSessionCreateRequest request, String fingerprint) {
    requireSelfUser(callerId, userId);

    Optional<PracticeSession> existing = sessions.findById(request.sessionId());
    if (existing.isPresent()) {
      return resolveExistingSession(existing.get(), callerId, fingerprint);
    }

    ScoreVersion version =
        scoreVersions
            .findById(request.versionId())
            .orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
    Score score =
        scores
            .findById(version.getScoreId())
            .orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
    if (!orgAccess.canView(callerId, score.getGroupId())) {
      throw new DomainException(HttpProblem.NOT_FOUND);
    }
    if (!version.isActive()) {
      throw new DomainException(ApiErrorCode.VERSION_NOT_ACTIVE);
    }
    if (versionReadiness.readinessOf(version) != Readiness.READY) {
      throw new DomainException(ApiErrorCode.VERSION_NOT_READY);
    }
    boolean partBelongs =
        scoreParts
            .findById(request.scorePartId())
            .filter(part -> part.getScoreId().equals(score.getId()))
            .isPresent();
    if (!partBelongs) {
      throw new DomainException(ApiErrorCode.INVALID_REFERENCE);
    }

    Instant startedAt = PracticeClockPolicy.truncateToMicros(request.startedAt());
    clockPolicy.validateSessionStart(startedAt);

    PracticeSession created =
        new PracticeSession(
            request.sessionId(),
            userId,
            version.getId(),
            request.scorePartId(),
            jsonPayloads.write(request.rangeSnapshot()),
            request.bpm(),
            jsonPayloads.write(request.judgmentSnapshot()),
            jsonPayloads.write(request.accompanimentSnapshot()),
            startedAt,
            fingerprint);
    sessions.saveAndFlush(created);
    return new SessionCreateOutcome(PracticeSessionResponse.of(created, jsonPayloads), true);
  }

  private SessionCreateOutcome resolveExistingSession(
      PracticeSession existing, UUID callerId, String fingerprint) {
    if (!existing.getUserId().equals(callerId)
        || !existing.getRequestFingerprint().equals(fingerprint)) {
      throw new DomainException(ApiErrorCode.SESSION_ID_CONFLICT);
    }
    return new SessionCreateOutcome(PracticeSessionResponse.of(existing, jsonPayloads), false);
  }

  private PracticeSessionEndResultResponse closeLockedSession(
      PracticeSession session, SessionStatus targetStatus, OffsetDateTime requestedEnd) {
    List<PracticeRun> sessionRuns = runs.findBySessionIdOrderByRunNumberAscIdAsc(session.getId());
    Instant latestRunEndedAt =
        sessionRuns.stream()
            .map(PracticeRun::getEndedAt)
            .max(Comparator.naturalOrder())
            .orElse(null);

    if (targetStatus == SessionStatus.ENDED) {
      Instant endedAt = PracticeClockPolicy.truncateToMicros(requestedEnd);
      clockPolicy.validateSessionEnd(session.getStartedAt(), latestRunEndedAt, endedAt);
      long creditedSeconds = Duration.between(session.getStartedAt(), endedAt).getSeconds();
      session.end(SessionStatus.ENDED, endedAt, creditedSeconds);
    } else {
      Instant effectiveEndedAt = latestRunEndedAt;
      long creditedSeconds =
          effectiveEndedAt == null
              ? 0L
              : Duration.between(session.getStartedAt(), effectiveEndedAt).getSeconds();
      session.end(SessionStatus.ABORTED, effectiveEndedAt, creditedSeconds);
    }

    PracticeReportResponse reportResponse = null;
    if (!sessionRuns.isEmpty()) {
      List<ComprehensiveFeedback> sessionFeedbacks = feedbacks.findBySessionId(session.getId());
      PracticeReport report = reportGenerator.generate(session, sessionFeedbacks);
      reports.saveAndFlush(report);
      reportResponse = PracticeReportResponse.of(report, jsonPayloads);
    }

    sessions.flush();
    return new PracticeSessionEndResultResponse(
        PracticeSessionResponse.of(session, jsonPayloads), reportResponse);
  }

  private static void validateStatsRange(
      LocalDate from, LocalDate to, LocalDate signUpDate, LocalDate today) {
    List<FieldErrorResponse> errors = new ArrayList<>();
    if (from.isAfter(to)) {
      errors.add(new FieldErrorResponse("from", "from must not be after to"));
    }
    if (from.isBefore(signUpDate)) {
      errors.add(new FieldErrorResponse("from", "from must not be before user sign-up date"));
    }
    if (to.isAfter(today)) {
      errors.add(new FieldErrorResponse("to", "to must not be after today"));
    }
    if (!from.isAfter(to) && to.toEpochDay() - from.toEpochDay() >= MAX_STATS_RANGE_DAYS) {
      errors.add(
          new FieldErrorResponse(
              "to", "date range must not exceed " + MAX_STATS_RANGE_DAYS + " days"));
    }
    if (!errors.isEmpty()) {
      Map<String, Object> extensions = new LinkedHashMap<>();
      extensions.put("detail", "Validation failed");
      extensions.put("errors", List.copyOf(errors));
      throw new DomainException(VALIDATION_PROBLEM, extensions);
    }
  }

  private void requireSelfUser(UUID callerId, UUID userId) {
    if (!userId.equals(callerId)) {
      throw new DomainException(
          users.existsById(userId) ? HttpProblem.FORBIDDEN : HttpProblem.NOT_FOUND);
    }
  }

  private PracticeSession findOwnedSession(UUID callerId, UUID sessionId) {
    PracticeSession session =
        sessions.findById(sessionId).orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
    if (!session.getUserId().equals(callerId)) {
      throw new DomainException(HttpProblem.NOT_FOUND);
    }
    return session;
  }

  private PracticeSession lockOwnedSession(UUID callerId, UUID sessionId) {
    PracticeSession session =
        sessions
            .findByIdForUpdate(sessionId)
            .orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
    if (!session.getUserId().equals(callerId)) {
      throw new DomainException(HttpProblem.NOT_FOUND);
    }
    return session;
  }
}
