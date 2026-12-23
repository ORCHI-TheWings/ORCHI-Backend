package com.thewings.orci.score.access;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.thewings.orci.common.error.DomainException;
import com.thewings.orci.common.error.HttpProblem;
import com.thewings.orci.common.id.Ids;
import com.thewings.orci.org.GroupKind;
import com.thewings.orci.org.GroupStatus;
import com.thewings.orci.org.Membership;
import com.thewings.orci.org.MembershipRepository;
import com.thewings.orci.org.MembershipRole;
import com.thewings.orci.org.MembershipStatus;
import com.thewings.orci.org.PartGroup;
import com.thewings.orci.org.PartGroupRepository;
import com.thewings.orci.org.access.OrgAccess;
import com.thewings.orci.score.Score;
import com.thewings.orci.score.ScoreRepository;
import com.thewings.orci.score.ScoreVersion;
import com.thewings.orci.score.ScoreVersionRepository;
import com.thewings.orci.score.SourceType;
import com.thewings.orci.score.spi.PracticeHistoryLookup;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/**
 * Score-level and version-level permission predicates of {@link ScoreAccess}: {@code VIEWER},
 * {@code MANAGER}, {@code HISTORY}, {@code VERSION_VIEWER}, {@code AUTHOR} and {@code
 * ABOVE_AUTHOR}.
 */
class ScoreAccessTest {

  private static final Instant NOW = Instant.parse("2026-11-05T09:00:00Z");

  private final UUID user = Ids.next();
  private final Score score = new Score(Ids.next(), "1악장", "교향곡", SourceType.UPLOADED);
  private final OrgAccess orgAccess = mock(OrgAccess.class);
  private final ScoreRepository scores = mock(ScoreRepository.class);
  private final ScoreVersionRepository versions = mock(ScoreVersionRepository.class);
  private final PartGroupRepository partGroups = mock(PartGroupRepository.class);
  private final MembershipRepository memberships = mock(MembershipRepository.class);

  @Test
  void historyGrantsReadingOnly() {
    PracticeHistoryLookup history = mock(PracticeHistoryLookup.class);
    when(history.hasSessionOnScore(user, score.getId())).thenReturn(true);
    ScoreAccess access = access(Map.of("history", history));

    assertThatCode(() -> access.requireVisible(user, score)).doesNotThrowAnyException();
    assertThatThrownBy(() -> access.requireManager(user, score))
        .isInstanceOfSatisfying(
            DomainException.class, e -> assertProblem(e, HttpProblem.FORBIDDEN));
  }

  @Test
  void withoutViewOrHistoryTheScoreIsNotFound() {
    ScoreAccess access = access(Map.of("history", mock(PracticeHistoryLookup.class)));

    assertThatThrownBy(() -> access.requireVisible(user, score))
        .isInstanceOfSatisfying(
            DomainException.class, e -> assertProblem(e, HttpProblem.NOT_FOUND));
    assertThatThrownBy(() -> access.requireManager(user, score))
        .isInstanceOfSatisfying(
            DomainException.class, e -> assertProblem(e, HttpProblem.NOT_FOUND));
  }

  @Test
  void withoutLookupNobodyHasHistory() {
    ScoreAccess access = access(Map.of());

    assertThatThrownBy(() -> access.requireVisible(user, score))
        .isInstanceOfSatisfying(
            DomainException.class, e -> assertProblem(e, HttpProblem.NOT_FOUND));
  }

  @Test
  void viewersReadAndManagersChange() {
    UUID viewer = Ids.next();
    UUID manager = Ids.next();
    when(orgAccess.canView(viewer, score.getGroupId())).thenReturn(true);
    when(orgAccess.canView(manager, score.getGroupId())).thenReturn(true);
    when(orgAccess.canManage(manager, score.getGroupId())).thenReturn(true);
    ScoreAccess access = access(Map.of());

    assertThatCode(() -> access.requireVisible(viewer, score)).doesNotThrowAnyException();
    assertThatThrownBy(() -> access.requireManager(viewer, score))
        .isInstanceOfSatisfying(
            DomainException.class, e -> assertProblem(e, HttpProblem.FORBIDDEN));
    assertThatCode(() -> access.requireManager(manager, score)).doesNotThrowAnyException();
  }

  @Test
  void versionViewerAllowsMembersOnActiveOnlyAndManagersOrHistoryOnAll() {
    final UUID member = Ids.next();
    UUID manager = Ids.next();
    final UUID historyUser = Ids.next();
    final ScoreVersion draft = new ScoreVersion(score.getId(), null, manager, null, NOW);
    ScoreVersion active = new ScoreVersion(score.getId(), null, manager, null, NOW);
    active.publish(manager, NOW);
    ScoreVersion superseded = new ScoreVersion(score.getId(), null, manager, null, NOW);
    superseded.publish(manager, NOW);
    superseded.supersede(NOW);

    when(scores.findById(score.getId())).thenReturn(Optional.of(score));
    when(versions.findById(draft.getId())).thenReturn(Optional.of(draft));
    when(versions.findById(active.getId())).thenReturn(Optional.of(active));
    when(versions.findById(superseded.getId())).thenReturn(Optional.of(superseded));
    when(orgAccess.canView(member, score.getGroupId())).thenReturn(true);
    when(orgAccess.canManage(manager, score.getGroupId())).thenReturn(true);

    PracticeHistoryLookup history = mock(PracticeHistoryLookup.class);
    when(history.hasSessionOnVersion(historyUser, superseded.getId())).thenReturn(true);
    ScoreAccess access = access(Map.of("history", history));

    assertThat(access.isVersionViewer(member, active.getId())).isTrue();
    assertThat(access.isVersionViewer(member, draft.getId())).isFalse();
    assertThat(access.isVersionViewer(member, superseded.getId())).isFalse();

    assertThat(access.isVersionViewer(manager, draft.getId())).isTrue();
    assertThat(access.isVersionViewer(manager, active.getId())).isTrue();
    assertThat(access.isVersionViewer(manager, superseded.getId())).isTrue();

    assertThat(access.isVersionViewer(historyUser, superseded.getId())).isTrue();
    assertThat(access.isVersionViewer(historyUser, draft.getId())).isFalse();
    assertThat(access.isAuthor(manager, draft.getId())).isTrue();
    assertThat(access.isAuthor(member, draft.getId())).isFalse();
  }

  @Test
  void aboveAuthorRequiresStrictAncestorActiveLeaderMembership() {
    PartGroup root = new PartGroup("R", GroupKind.ENSEMBLE, NOW);
    PartGroup part = new PartGroup(root, "P", NOW);
    Score partScore = new Score(part.getId(), "파트보", "교향곡", SourceType.UPLOADED);
    UUID conductor = Ids.next();
    UUID partLeader = Ids.next();
    UUID formerLeader = Ids.next();

    ScoreVersion leaderDraft = new ScoreVersion(partScore.getId(), null, partLeader, null, NOW);
    ScoreVersion conductorDraft = new ScoreVersion(partScore.getId(), null, conductor, null, NOW);
    ScoreVersion withdrawnDraft =
        new ScoreVersion(partScore.getId(), null, formerLeader, null, NOW);

    when(scores.findById(partScore.getId())).thenReturn(Optional.of(partScore));
    when(versions.findById(leaderDraft.getId())).thenReturn(Optional.of(leaderDraft));
    when(versions.findById(conductorDraft.getId())).thenReturn(Optional.of(conductorDraft));
    when(versions.findById(withdrawnDraft.getId())).thenReturn(Optional.of(withdrawnDraft));
    when(orgAccess.canManage(conductor, part.getId())).thenReturn(true);
    when(orgAccess.canManage(partLeader, part.getId())).thenReturn(true);
    when(partGroups.findRootGroupIdById(part.getId())).thenReturn(Optional.of(root.getId()));
    when(partGroups.findByRootGroupIdAndGroupStatus(root.getId(), GroupStatus.ACTIVE))
        .thenReturn(List.of(root, part));
    when(memberships.findByUserIdAndRootGroupIdAndMembershipStatus(
            conductor, root.getId(), MembershipStatus.ACTIVE))
        .thenReturn(
            Optional.of(
                new Membership(conductor, root.getId(), root.getId(), MembershipRole.LEADER, NOW)));
    when(memberships.findByUserIdAndRootGroupIdAndMembershipStatus(
            partLeader, root.getId(), MembershipStatus.ACTIVE))
        .thenReturn(
            Optional.of(
                new Membership(
                    partLeader, part.getId(), root.getId(), MembershipRole.LEADER, NOW)));
    when(memberships.findByUserIdAndRootGroupIdAndMembershipStatus(
            formerLeader, root.getId(), MembershipStatus.ACTIVE))
        .thenReturn(Optional.empty());

    ScoreAccess access = access(Map.of());

    // Conductor (R) is strictly above part leader (P).
    assertThat(access.isAboveAuthor(conductor, leaderDraft.getId())).isTrue();
    // Part leader (P) is not above conductor (R).
    assertThat(access.isAboveAuthor(partLeader, conductorDraft.getId())).isFalse();
    // Same group is not strictly above.
    assertThat(access.isAboveAuthor(partLeader, leaderDraft.getId())).isFalse();
    // Author with no active membership has no strict ancestor.
    assertThat(access.isAboveAuthor(partLeader, withdrawnDraft.getId())).isFalse();
    assertThat(access.isAboveAuthor(conductor, withdrawnDraft.getId())).isFalse();
  }

  private ScoreAccess access(Map<String, PracticeHistoryLookup> lookups) {
    StaticListableBeanFactory beans = new StaticListableBeanFactory();
    lookups.forEach(beans::addBean);
    return new ScoreAccess(
        orgAccess,
        beans.getBeanProvider(PracticeHistoryLookup.class),
        scores,
        versions,
        partGroups,
        memberships);
  }

  private static void assertProblem(DomainException exception, HttpProblem expected) {
    assertThat(exception.problem()).isEqualTo(expected);
  }
}
