package com.thewings.orchi.practice;

import com.thewings.orchi.score.spi.PracticeHistoryLookup;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@link PracticeHistoryLookup} backed by {@link PracticeSessionRepository}.
 *
 * <p>Supplies the {@code HISTORY(v)} predicate to the {@code score} package so that users can keep
 * reading superseded or discarded versions referenced by their own practice sessions.
 */
@Component
@Transactional(readOnly = true)
public class PracticeHistoryLookupImpl implements PracticeHistoryLookup {

  private final PracticeSessionRepository sessions;

  PracticeHistoryLookupImpl(PracticeSessionRepository sessions) {
    this.sessions = sessions;
  }

  @Override
  public boolean hasSessionOnVersion(UUID userId, UUID versionId) {
    return sessions.existsByUserIdAndVersionId(userId, versionId);
  }

  @Override
  public boolean hasSessionOnScore(UUID userId, UUID scoreId) {
    return sessions.existsByUserIdAndScoreId(userId, scoreId);
  }
}
