package com.thewings.orchi.score;

import com.thewings.orchi.account.UserRepository;
import com.thewings.orchi.common.error.DomainException;
import com.thewings.orchi.common.error.HttpProblem;
import com.thewings.orchi.common.page.PageParams;
import com.thewings.orchi.org.PartGroup;
import com.thewings.orchi.org.PartGroupRepository;
import com.thewings.orchi.org.access.OrgAccess;
import com.thewings.orchi.score.access.ScoreAccess;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Score operations ({@code /scores} and the score lists).
 *
 * <p>A score belongs to its owning group: everyone who may see that group reads it, and a manager
 * of that group changes it. A practice history on the score also grants reading ({@link
 * ScoreAccess}). Lists show the newest score first. A score cannot be deleted; it is discarded with
 * its owning group.
 */
@Service
public class ScoreService {

  /** Newest first; the ID grows with creation time. */
  private static final Sort NEWEST_FIRST = Sort.by(Sort.Order.desc("id"));

  private final ScoreRepository scores;
  private final PartGroupRepository groups;
  private final UserRepository users;
  private final OrgAccess orgAccess;
  private final ScoreAccess scoreAccess;

  ScoreService(
      ScoreRepository scores,
      PartGroupRepository groups,
      UserRepository users,
      OrgAccess orgAccess,
      ScoreAccess scoreAccess) {
    this.scores = scores;
    this.groups = groups;
    this.users = users;
    this.orgAccess = orgAccess;
    this.scoreAccess = scoreAccess;
  }

  /** Returns a page of the scores owned by the group ({@code VIEWER(g)}). */
  @Transactional(readOnly = true)
  public ScorePage listGroupScores(UUID callerId, UUID groupId, PageParams paging) {
    orgAccess.requireVisible(callerId, groupId);
    return ScorePage.of(scores.findByGroupId(groupId, paging.toPageable(NEWEST_FIRST)));
  }

  /**
   * Creates a score owned by the group ({@code MANAGER(g)}). A score of the top group (the full
   * score) is therefore created only by the conductor, the LEADER of the top group.
   */
  @Transactional
  public ScoreResponse createScore(UUID callerId, UUID groupId, ScoreCreateRequest request) {
    orgAccess.requireManager(callerId, groupId);
    Score score =
        scores.save(new Score(groupId, request.title(), request.songTitle(), request.sourceType()));
    return ScoreResponse.of(score);
  }

  /**
   * Returns a page of the scores of every group the caller may see, each with its owning group
   * ({@code SELF}).
   *
   * @throws DomainException {@code 404} when no user has this ID, {@code 403} for another user
   */
  @Transactional(readOnly = true)
  public UserScoreItemPage listUserScores(UUID callerId, UUID userId, PageParams paging) {
    if (!userId.equals(callerId)) {
      throw new DomainException(
          users.existsById(userId) ? HttpProblem.FORBIDDEN : HttpProblem.NOT_FOUND);
    }
    Set<UUID> groupIds = orgAccess.viewableGroupIds(userId);
    Pageable pageable = paging.toPageable(NEWEST_FIRST);
    Page<Score> page =
        groupIds.isEmpty() ? Page.empty(pageable) : scores.findByGroupIdIn(groupIds, pageable);
    List<UUID> ownerIds = page.getContent().stream().map(Score::getGroupId).distinct().toList();
    Map<UUID, PartGroup> owners =
        groups.findAllById(ownerIds).stream()
            .collect(Collectors.toMap(PartGroup::getId, Function.identity()));
    return UserScoreItemPage.of(page, owners);
  }

  /** Returns the score ({@code VIEWER(소유 그룹) ∨ HISTORY}). */
  @Transactional(readOnly = true)
  public ScoreResponse getScore(UUID callerId, UUID scoreId) {
    Score score = find(scoreId);
    scoreAccess.requireVisible(callerId, score);
    return ScoreResponse.of(score);
  }

  /**
   * Changes the title and song title ({@code MANAGER(소유 그룹)}); {@code sourceType} never changes.
   * The score row is locked first, so concurrent changes of different fields are all kept.
   */
  @Transactional
  public ScoreResponse updateScore(UUID callerId, UUID scoreId, ScoreUpdateRequest request) {
    Score score =
        scores
            .findByIdForUpdate(scoreId)
            .orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
    scoreAccess.requireManager(callerId, score);
    if (request.title() != null) {
      score.rename(request.title());
    }
    if (request.songTitle() != null) {
      score.changeSongTitle(request.songTitle());
    }
    return ScoreResponse.of(score);
  }

  private Score find(UUID scoreId) {
    return scores.findById(scoreId).orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
  }
}
