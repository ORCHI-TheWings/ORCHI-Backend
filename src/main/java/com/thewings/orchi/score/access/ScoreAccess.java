package com.thewings.orchi.score.access;

import com.thewings.orchi.common.error.DomainException;
import com.thewings.orchi.common.error.HttpProblem;
import com.thewings.orchi.org.GroupStatus;
import com.thewings.orchi.org.Membership;
import com.thewings.orchi.org.MembershipRepository;
import com.thewings.orchi.org.MembershipStatus;
import com.thewings.orchi.org.PartGroup;
import com.thewings.orchi.org.PartGroupRepository;
import com.thewings.orchi.org.access.OrgAccess;
import com.thewings.orchi.score.Score;
import com.thewings.orchi.score.ScoreRepository;
import com.thewings.orchi.score.ScoreVersion;
import com.thewings.orchi.score.ScoreVersionRepository;
import com.thewings.orchi.score.spi.PracticeHistoryLookup;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Score and version permission predicates of the specification (§1.4).
 *
 * <ul>
 *   <li>{@code VIEWER(소유 그룹) ∨ HISTORY(그 악보의 버전)}: {@link #canView}
 *   <li>{@code MANAGER(소유 그룹)}: {@link #canManage}
 *   <li>{@code VERSION_VIEWER(v)}: {@link #isVersionViewer} — {@code (v.ACTIVE ∧ VIEWER(소유 그룹)) ∨
 *       MANAGER(소유 그룹) ∨ HISTORY(v)}
 *   <li>{@code AUTHOR(v)}: {@link #isAuthor} — {@code userId.equals(v.createdBy)}
 *   <li>{@code ABOVE_AUTHOR(v)}: {@link #isAboveAuthor} — {@code MANAGER(소유 그룹)} and the caller's
 *       active LEADER group is a strict ancestor of the author's active membership group in the
 *       same orchestra tree
 * </ul>
 *
 * <p>{@code HISTORY} grants reading only, also after the owning group was discarded or the user
 * left it; without a {@link PracticeHistoryLookup} implementation nobody has a history. Enforcement
 * methods always check visibility ({@code 404}) before permission ({@code 403}), so a resource
 * outside the caller's view never reveals that it exists.
 */
@Component
@Transactional(readOnly = true)
public class ScoreAccess {

  private final OrgAccess orgAccess;
  private final ObjectProvider<PracticeHistoryLookup> histories;
  private final ScoreRepository scores;
  private final ScoreVersionRepository versions;
  private final PartGroupRepository partGroups;
  private final MembershipRepository memberships;

  ScoreAccess(
      OrgAccess orgAccess,
      ObjectProvider<PracticeHistoryLookup> histories,
      ScoreRepository scores,
      ScoreVersionRepository versions,
      PartGroupRepository partGroups,
      MembershipRepository memberships) {
    this.orgAccess = orgAccess;
    this.histories = histories;
    this.scores = scores;
    this.versions = versions;
    this.partGroups = partGroups;
    this.memberships = memberships;
  }

  /** Reports whether the user may read the score ({@code VIEWER(소유 그룹) ∨ HISTORY}). */
  public boolean canView(UUID userId, Score score) {
    return orgAccess.canView(userId, score.getGroupId()) || hasScoreHistory(userId, score.getId());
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

  /** Reports whether the user satisfies {@code VERSION_VIEWER(versionId)}. */
  public boolean isVersionViewer(UUID userId, UUID versionId) {
    Optional<ScoreVersion> version = versions.findById(versionId);
    if (version.isEmpty()) {
      return false;
    }
    Optional<Score> score = scores.findById(version.get().getScoreId());
    return score.isPresent() && isVersionViewer(userId, version.get(), score.get());
  }

  /** Reports whether the user satisfies {@code VERSION_VIEWER(version)} for its {@code score}. */
  public boolean isVersionViewer(UUID userId, ScoreVersion version, Score score) {
    if (version.isActive() && orgAccess.canView(userId, score.getGroupId())) {
      return true;
    }
    if (orgAccess.canManage(userId, score.getGroupId())) {
      return true;
    }
    return hasVersionHistory(userId, version.getId());
  }

  /** Reports whether {@code userId} is the author ({@code createdBy}) of {@code versionId}. */
  public boolean isAuthor(UUID userId, UUID versionId) {
    return versions.findById(versionId).map(version -> isAuthor(userId, version)).orElse(false);
  }

  /** Reports whether {@code userId} is the author ({@code createdBy}) of {@code version}. */
  public boolean isAuthor(UUID userId, ScoreVersion version) {
    return userId.equals(version.getCreatedBy());
  }

  /** Reports whether {@code userId} satisfies {@code ABOVE_AUTHOR(versionId)}. */
  public boolean isAboveAuthor(UUID userId, UUID versionId) {
    Optional<ScoreVersion> version = versions.findById(versionId);
    if (version.isEmpty()) {
      return false;
    }
    Optional<Score> score = scores.findById(version.get().getScoreId());
    return score.isPresent() && isAboveAuthor(userId, version.get(), score.get());
  }

  /**
   * Reports whether {@code userId} satisfies {@code ABOVE_AUTHOR(version)} for its {@code score}:
   * {@code MANAGER(소유 그룹)} and the caller's active LEADER group is a strict ancestor of the
   * author's active membership group in the same orchestra tree.
   */
  public boolean isAboveAuthor(UUID userId, ScoreVersion version, Score score) {
    UUID authorId = version.getCreatedBy();
    if (authorId == null || !orgAccess.canManage(userId, score.getGroupId())) {
      return false;
    }
    Optional<UUID> rootGroupId = partGroups.findRootGroupIdById(score.getGroupId());
    if (rootGroupId.isEmpty()) {
      return false;
    }
    Optional<Membership> callerMembership =
        memberships.findByUserIdAndRootGroupIdAndMembershipStatus(
            userId, rootGroupId.get(), MembershipStatus.ACTIVE);
    if (callerMembership.isEmpty() || !callerMembership.get().isLeader()) {
      return false;
    }
    Optional<Membership> authorMembership =
        memberships.findByUserIdAndRootGroupIdAndMembershipStatus(
            authorId, rootGroupId.get(), MembershipStatus.ACTIVE);
    if (authorMembership.isEmpty()) {
      return false;
    }
    UUID callerGroupId = callerMembership.get().getGroupId();
    UUID authorGroupId = authorMembership.get().getGroupId();
    if (callerGroupId.equals(authorGroupId)) {
      return false;
    }
    return isStrictAncestorInActiveTree(rootGroupId.get(), callerGroupId, authorGroupId);
  }

  /**
   * Returns the version if it exists and the caller satisfies {@code VERSION_VIEWER}.
   *
   * @throws DomainException {@code 404} when the version does not exist or is outside the caller's
   *     view
   */
  public ScoreVersion requireVersionViewer(UUID userId, UUID versionId) {
    ScoreVersion version =
        versions.findById(versionId).orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
    Score score =
        scores
            .findById(version.getScoreId())
            .orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
    requireVersionViewer(userId, version, score);
    return version;
  }

  /**
   * Checks that the caller satisfies {@code VERSION_VIEWER(version)}.
   *
   * @throws DomainException {@code 404} when outside the caller's view
   */
  public void requireVersionViewer(UUID userId, ScoreVersion version, Score score) {
    if (!isVersionViewer(userId, version, score)) {
      throw new DomainException(HttpProblem.NOT_FOUND);
    }
  }

  /**
   * Checks that the caller sees the version and manages its owning group.
   *
   * @throws DomainException {@code 404} when not {@code VERSION_VIEWER}, then {@code 403} when not
   *     {@code MANAGER(소유 그룹)}
   */
  public void requireVersionManager(UUID userId, ScoreVersion version, Score score) {
    requireVersionViewer(userId, version, score);
    if (!canManage(userId, score)) {
      throw new DomainException(HttpProblem.FORBIDDEN);
    }
  }

  /**
   * Checks that the caller sees the version and is its author ({@code AUTHOR(v)}).
   *
   * @throws DomainException {@code 404} when not {@code VERSION_VIEWER}, then {@code 403} when not
   *     {@code AUTHOR(v)}
   */
  public void requireAuthor(UUID userId, ScoreVersion version, Score score) {
    requireVersionViewer(userId, version, score);
    if (!isAuthor(userId, version)) {
      throw new DomainException(HttpProblem.FORBIDDEN);
    }
  }

  /**
   * Checks that the caller sees the version and may discard it ({@code AUTHOR(v) ∨
   * ABOVE_AUTHOR(v)}).
   *
   * @throws DomainException {@code 404} when not {@code VERSION_VIEWER}, then {@code 403} when
   *     neither {@code AUTHOR(v)} nor {@code ABOVE_AUTHOR(v)}
   */
  public void requireDiscardPermission(UUID userId, ScoreVersion version, Score score) {
    requireVersionViewer(userId, version, score);
    if (!isAuthor(userId, version) && !isAboveAuthor(userId, version, score)) {
      throw new DomainException(HttpProblem.FORBIDDEN);
    }
  }

  private boolean isStrictAncestorInActiveTree(
      UUID rootGroupId, UUID candidateAncestorId, UUID descendantId) {
    Map<UUID, PartGroup> byId = new HashMap<>();
    for (PartGroup group :
        partGroups.findByRootGroupIdAndGroupStatus(rootGroupId, GroupStatus.ACTIVE)) {
      byId.put(group.getId(), group);
    }
    PartGroup current = byId.get(descendantId);
    if (current == null) {
      return false;
    }
    for (PartGroup parent = byId.get(current.getParentGroupId());
        parent != null;
        parent = byId.get(parent.getParentGroupId())) {
      if (parent.getId().equals(candidateAncestorId)) {
        return true;
      }
    }
    return false;
  }

  private boolean hasScoreHistory(UUID userId, UUID scoreId) {
    return histories
        .orderedStream()
        .anyMatch(history -> history.hasSessionOnScore(userId, scoreId));
  }

  private boolean hasVersionHistory(UUID userId, UUID versionId) {
    return histories
        .orderedStream()
        .anyMatch(history -> history.hasSessionOnVersion(userId, versionId));
  }
}
