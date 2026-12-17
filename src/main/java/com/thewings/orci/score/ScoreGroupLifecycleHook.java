package com.thewings.orci.score;

import com.thewings.orci.common.error.ApiErrorCode;
import com.thewings.orci.common.error.DomainException;
import com.thewings.orci.jobs.JobService;
import com.thewings.orci.org.GroupStatus;
import com.thewings.orci.org.PartGroup;
import com.thewings.orci.org.PartGroupRepository;
import com.thewings.orci.org.spi.GroupLifecycleHook;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Applies score-version rules to organisation group lifecycle operations ({@code assignLeader} and
 * {@code deleteGroup}).
 *
 * <p>The {@code org} package invokes these hooks inside its transaction while holding the root
 * group lock. Locking scores in ascending ID order preserves the global lock order (user → root
 * group → score).
 */
@Component
class ScoreGroupLifecycleHook implements GroupLifecycleHook {

  private final PartGroupRepository groups;
  private final ScoreRepository scores;
  private final ScoreVersionRepository versions;
  private final JobService jobService;

  ScoreGroupLifecycleHook(
      PartGroupRepository groups,
      ScoreRepository scores,
      ScoreVersionRepository versions,
      JobService jobService) {
    this.groups = groups;
    this.scores = scores;
    this.versions = versions;
    this.jobService = jobService;
  }

  /**
   * Rejects leader hand-over when the outgoing leader still has an open {@code DRAFT} on any score
   * in {@code groupId}'s active subtree.
   */
  @Override
  @Transactional
  public void checkAssignLeader(UUID groupId, UUID currentLeaderUserId) {
    List<UUID> subtreeGroupIds = activeSubtreeGroupIds(groupId);
    if (subtreeGroupIds.isEmpty()) {
      return;
    }
    List<UUID> scoreIds =
        scores.findByGroupIdInOrderByIdAscForUpdate(subtreeGroupIds).stream()
            .map(Score::getId)
            .toList();
    if (scoreIds.isEmpty()) {
      return;
    }
    if (versions.existsByScoreIdInAndVersionStatusAndCreatedBy(
        scoreIds, VersionStatus.DRAFT, currentLeaderUserId)) {
      throw new DomainException(ApiErrorCode.LEADER_HAS_OPEN_DRAFT);
    }
  }

  /**
   * Rejects group deletion when any score owned by {@code groupId} has an open {@code DRAFT}
   * authored by someone other than {@code callerUserId}.
   */
  @Override
  @Transactional
  public void checkDeleteGroup(UUID groupId, UUID callerUserId) {
    List<UUID> scoreIds =
        scores.findByGroupIdOrderByIdAscForUpdate(groupId).stream().map(Score::getId).toList();
    if (scoreIds.isEmpty()) {
      return;
    }
    boolean hasForeignDraft =
        versions.findByScoreIdInAndVersionStatus(scoreIds, VersionStatus.DRAFT).stream()
            .anyMatch(draft -> !callerUserId.equals(draft.getCreatedBy()));
    if (hasForeignDraft) {
      throw new DomainException(ApiErrorCode.FOREIGN_DRAFT_OPEN);
    }
  }

  /**
   * Discards every non-discarded version of every score owned by {@code groupId} at {@code at} and
   * cancels active jobs on every version that transitions to {@code DISCARDED}; already-discarded
   * versions keep their original {@code statusChangedAt}.
   */
  @Override
  @Transactional
  public void onGroupDiscarded(UUID groupId, Instant at) {
    List<UUID> scoreIds =
        scores.findByGroupIdOrderByIdAscForUpdate(groupId).stream().map(Score::getId).toList();
    if (scoreIds.isEmpty()) {
      return;
    }
    List<ScoreVersion> toDiscard = new ArrayList<>();
    for (ScoreVersion version : versions.findByScoreIdIn(scoreIds)) {
      if (version.getVersionStatus() != VersionStatus.DISCARDED) {
        toDiscard.add(version);
      }
    }
    if (toDiscard.isEmpty()) {
      return;
    }
    // Cancel active jobs in ascending version ID order before changing version statuses so both
    // discard and worker-event paths acquire locks in job -> score_version order.
    toDiscard.sort(Comparator.comparing(ScoreVersion::getId));
    for (ScoreVersion version : toDiscard) {
      jobService.cancelActive(version.getId(), JobService.VERSION_DISCARDED);
    }
    for (ScoreVersion version : toDiscard) {
      version.discard(at);
    }
    versions.flush();
  }

  private List<UUID> activeSubtreeGroupIds(UUID groupId) {
    PartGroup target = groups.findById(groupId).orElse(null);
    if (target == null || !target.isActive()) {
      return List.of();
    }
    List<PartGroup> activeInTree =
        groups.findByRootGroupIdAndGroupStatus(target.getRootGroupId(), GroupStatus.ACTIVE);
    Map<UUID, List<UUID>> children = new HashMap<>();
    for (PartGroup group : activeInTree) {
      if (group.getParentGroupId() != null) {
        children
            .computeIfAbsent(group.getParentGroupId(), parent -> new ArrayList<>())
            .add(group.getId());
      }
    }
    List<UUID> result = new ArrayList<>();
    Deque<UUID> pending = new ArrayDeque<>();
    pending.add(groupId);
    while (!pending.isEmpty()) {
      UUID current = pending.poll();
      result.add(current);
      pending.addAll(children.getOrDefault(current, List.of()));
    }
    return result;
  }
}
