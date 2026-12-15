package com.thewings.orci.score.access;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.thewings.orci.common.error.DomainException;
import com.thewings.orci.common.error.HttpProblem;
import com.thewings.orci.common.id.Ids;
import com.thewings.orci.org.access.OrgAccess;
import com.thewings.orci.score.Score;
import com.thewings.orci.score.SourceType;
import com.thewings.orci.score.spi.PracticeHistoryLookup;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/**
 * {@code VIEWER(소유 그룹) ∨ HISTORY} grants reading a score; only {@code MANAGER(소유 그룹)} grants
 * changing it, and a reader who may not change it is told {@code 403}, anyone else {@code 404}.
 */
class ScoreAccessTest {

  private final UUID user = Ids.next();
  private final Score score = new Score(Ids.next(), "1악장", "교향곡", SourceType.UPLOADED);
  private final OrgAccess orgAccess = mock(OrgAccess.class);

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

  private ScoreAccess access(Map<String, PracticeHistoryLookup> lookups) {
    StaticListableBeanFactory beans = new StaticListableBeanFactory();
    lookups.forEach(beans::addBean);
    return new ScoreAccess(orgAccess, beans.getBeanProvider(PracticeHistoryLookup.class));
  }

  private static void assertProblem(DomainException exception, HttpProblem expected) {
    assertThat(exception.problem()).isEqualTo(expected);
  }
}
