package com.thewings.orci.ops;

import com.thewings.orci.practice.PracticeProperties;
import com.thewings.orci.practice.PracticeSessionRepository;
import com.thewings.orci.practice.PracticeSessionService;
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
 * orci.practice.stale-after} (default {@code 12h}) as {@code ABORTED} (E-12).
 */
@Component
public class StaleSessionCleanupJob {

  private static final Logger LOG = LoggerFactory.getLogger(StaleSessionCleanupJob.class);

  private final PracticeSessionRepository sessions;
  private final PracticeSessionService sessionService;
  private final PracticeProperties practiceProperties;
  private final Clock clock;

  /** Creates a stale-session cleanup job. */
  public StaleSessionCleanupJob(
      PracticeSessionRepository sessions,
      PracticeSessionService sessionService,
      PracticeProperties practiceProperties,
      Clock clock) {
    this.sessions = Objects.requireNonNull(sessions, "sessions");
    this.sessionService = Objects.requireNonNull(sessionService, "sessionService");
    this.practiceProperties = Objects.requireNonNull(practiceProperties, "practiceProperties");
    this.clock = Objects.requireNonNull(clock, "clock");
  }

  /**
   * Finds all {@code IN_PROGRESS} sessions older than {@code orci.practice.stale-after} and aborts
   * each in its own locked transaction.
   *
   * @return number of stale sessions closed by this pass
   */
  public int runOnce() {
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
