package com.thewings.orci.score.access;

import com.thewings.orci.common.error.DomainException;
import com.thewings.orci.common.error.HttpProblem;
import com.thewings.orci.org.access.OrgAccess;
import com.thewings.orci.score.Score;
import com.thewings.orci.score.spi.PracticeHistoryLookup;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Score permission predicates of the specification (§1.4) at the level of a score and its owning
 * group ({@code Score.groupId}).
 *
 * <ul>
 *   <li>{@code VIEWER(소유 그룹) ∨ HISTORY(그 악보의 버전)}: {@link #canView} — the user may see the owning
 *       group ({@link OrgAccess#canView}), or a practice session of the user refers to a version of
 *       the score ({@link PracticeHistoryLookup#hasSessionOnScore}).
 *   <li>{@code MANAGER(소유 그룹)}: {@link #canManage} — {@link OrgAccess#canManage} of the owning
 *       group.
 * </ul>
 *
 * <p>{@code HISTORY} grants reading only, also after the owning group was discarded or the user
 * left it; without a {@link PracticeHistoryLookup} implementation nobody has a history. Services
 * call {@link #requireVisible} ({@code 404}) or {@link #requireManager} ({@code 404}, then {@code
 * 403}), so a score outside the caller's view never reveals that it exists.
 */
@Component
@Transactional(readOnly = true)
public class ScoreAccess {

  private final OrgAccess orgAccess;
  private final ObjectProvider<PracticeHistoryLookup> histories;

  ScoreAccess(OrgAccess orgAccess, ObjectProvider<PracticeHistoryLookup> histories) {
    this.orgAccess = orgAccess;
    this.histories = histories;
  }

  /** Reports whether the user may read the score ({@code VIEWER(소유 그룹) ∨ HISTORY}). */
  public boolean canView(UUID userId, Score score) {
    return orgAccess.canView(userId, score.getGroupId()) || hasHistory(userId, score.getId());
  }

  /** Reports whether the user may change the score and its parts ({@code MANAGER(소유 그룹)}). */
  public boolean canManage(UUID userId, Score score) {
    return orgAccess.canManage(userId, score.getGroupId());
  }

  /**
   * Checks that the user may read the score.
   *
   * @throws DomainException {@code 404} when the user neither sees the owning group nor has a
   *     practice history on the score
   */
  public void requireVisible(UUID userId, Score score) {
    if (!canView(userId, score)) {
      throw new DomainException(HttpProblem.NOT_FOUND);
    }
  }

  /**
   * Checks that the user may change the score and its parts.
   *
   * @throws DomainException {@code 404} as {@link #requireVisible}, then {@code 403} when the user
   *     sees the score but may not manage its owning group
   */
  public void requireManager(UUID userId, Score score) {
    if (canManage(userId, score)) {
      return;
    }
    requireVisible(userId, score);
    throw new DomainException(HttpProblem.FORBIDDEN);
  }

  private boolean hasHistory(UUID userId, UUID scoreId) {
    return histories
        .orderedStream()
        .anyMatch(history -> history.hasSessionOnScore(userId, scoreId));
  }
}
