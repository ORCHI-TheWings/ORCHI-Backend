package com.thewings.orchi.ops;

import com.thewings.orchi.practice.PracticeProperties;
import com.thewings.orchi.practice.PracticeSessionRepository;
import com.thewings.orchi.practice.PracticeSessionService;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Closes abandoned {@code IN_PROGRESS} practice sessions whose {@code startedAt} passed {@code
 * orchi.practice.stale-after} (default {@code 12h}) as {@code ABORTED} (E-12).
 *
 * <p>Acquires a PostgreSQL advisory lock ({@link #ADVISORY_LOCK_KEY}) so only one instance runs
 * cleanup at a time.
 */
@Component
public class StaleSessionCleanupJob {

  /** Distinct PostgreSQL advisory lock key for stale-session cleanup. */
  public static final long ADVISORY_LOCK_KEY = 0x4F524349_00000001L;

  private static final Logger LOG = LoggerFactory.getLogger(StaleSessionCleanupJob.class);

  private final PracticeSessionRepository sessions;
  private final PracticeSessionService sessionService;
  private final PracticeProperties practiceProperties;
  private final Clock clock;
  private final PgAdvisoryLock advisoryLock;

  /** Creates a stale-session cleanup job coordinated by {@code advisoryLock}. */
  public StaleSessionCleanupJob(
      PracticeSessionRepository sessions,
      PracticeSessionService sessionService,
      PracticeProperties practiceProperties,
      Clock clock,
      PgAdvisoryLock advisoryLock) {
    this.sessions = Objects.requireNonNull(sessions, "sessions");
    this.sessionService = Objects.requireNonNull(sessionService, "sessionService");
    this.practiceProperties = Objects.requireNonNull(practiceProperties, "practiceProperties");
    this.clock = Objects.requireNonNull(clock, "clock");
    this.advisoryLock = Objects.requireNonNull(advisoryLock, "advisoryLock");
  }

  /**
   * Finds all {@code IN_PROGRESS} sessions older than {@code orchi.practice.stale-after} and aborts
   * each in its own locked transaction. Skips immediately (returning {@code 0}) if another instance
   * holds {@link #ADVISORY_LOCK_KEY}.
   *
   * @return number of stale sessions closed by this pass
   */
  public int runOnce() {
    return advisoryLock.runIfAcquired(
        ADVISORY_LOCK_KEY, "stale-session-cleanup", this::abortStaleSessions, 0);
  }

  private int abortStaleSessions() {
    Instant cutoff = clock.instant().minus(practiceProperties.staleAfter());
    List<UUID> staleIds = sessions.findStaleInProgressIds(cutoff);
    int closed = 0;
    for (UUID sessionId : staleIds) {
      try {
        if (sessionService.abortStaleSession(sessionId)) {
          closed++;
        }
      } catch (RuntimeException exception) {
        LOG.warn("Failed to abort stale practice session {}", sessionId, exception);
      }
    }
    return closed;
  }
}
