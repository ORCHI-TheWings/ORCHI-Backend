package com.thewings.orchi.score;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.thewings.orchi.common.id.Ids;
import com.thewings.orchi.jobs.JobService;
import com.thewings.orchi.jobs.JobStatus;
import com.thewings.orchi.jobs.JobType;
import com.thewings.orchi.jobs.ProcessingJob;
import com.thewings.orchi.score.ScoreVersionReadiness.Snapshot;
import com.thewings.orchi.score.spi.NotationStats;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/** Unit tests for {@link ScoreVersionReadiness} read-model rules. */
class ScoreVersionReadinessTest {

  private static final Instant NOW = Instant.parse("2026-11-05T09:00:00Z");

  private final ScoreVersionRepository versions = mock(ScoreVersionRepository.class);
  private final JobService jobService = mock(JobService.class);

  @Test
  void supersededAndDiscardedHaveNullReadinessAndCount() {
    UUID scoreId = Ids.next();
    UUID author = Ids.next();
    ScoreVersion superseded = new ScoreVersion(scoreId, null, author, null, NOW);
    superseded.publish(author, NOW);
    superseded.supersede(NOW);
    ScoreVersion discarded = new ScoreVersion(scoreId, null, author, null, NOW);
    discarded.discard(NOW);

    ScoreVersionReadiness readiness = readiness(null);

    assertThat(readiness.snapshotOf(superseded)).isEqualTo(Snapshot.NONE);
    assertThat(readiness.snapshotOf(discarded)).isEqualTo(Snapshot.NONE);
  }

  @Test
  void withoutMeasuresOrActiveRecognitionJobReturnsReadOnlyAndZeroUncertain() {
    ScoreVersion draft = new ScoreVersion(Ids.next(), null, Ids.next(), null, NOW);
    when(jobService.latest(JobType.RECOGNITION, draft.getId())).thenReturn(Optional.empty());

    Snapshot snapshot = readiness(null).snapshotOf(draft);

    assertThat(snapshot.readiness()).isEqualTo(Readiness.READ_ONLY);
    assertThat(snapshot.uncertainElementCount()).isZero();
  }

  @Test
  void derivedVersionFollowsRootRecognitionJobWhenQueuedOrRunning() {
    UUID scoreId = Ids.next();
    UUID author = Ids.next();
    ScoreVersion root = new ScoreVersion(scoreId, null, author, null, NOW);
    root.publish(author, NOW);
    ScoreVersion derived = new ScoreVersion(scoreId, root.getId(), author, null, NOW);

    ProcessingJob running = mock(ProcessingJob.class);
    when(running.getStatus()).thenReturn(JobStatus.RUNNING);

    when(versions.findBaseChainRootId(derived.getId())).thenReturn(Optional.of(root.getId()));
    when(jobService.latest(JobType.RECOGNITION, derived.getId())).thenReturn(Optional.empty());
    when(jobService.latest(JobType.RECOGNITION, root.getId())).thenReturn(Optional.of(running));

    Snapshot snapshot = readiness(null).snapshotOf(derived);

    assertThat(snapshot.readiness()).isEqualTo(Readiness.RECOGNIZING);
    assertThat(snapshot.uncertainElementCount()).isZero();
  }

  @Test
  void derivedVersionFallsBackToSelfWhenBaseChainQueryReturnsEmpty() {
    UUID scoreId = Ids.next();
    UUID author = Ids.next();
    ScoreVersion derived = new ScoreVersion(scoreId, Ids.next(), author, null, NOW);

    when(versions.findBaseChainRootId(derived.getId())).thenReturn(Optional.empty());
    when(jobService.latest(JobType.RECOGNITION, derived.getId())).thenReturn(Optional.empty());

    Snapshot snapshot = readiness(null).snapshotOf(derived);

    assertThat(snapshot.readiness()).isEqualTo(Readiness.READ_ONLY);
    assertThat(snapshot.uncertainElementCount()).isZero();
  }

  @Test
  void measuresDetermineNeedsReviewVersusReady() {
    ScoreVersion version = new ScoreVersion(Ids.next(), null, Ids.next(), null, NOW);
    ProcessingJob succeeded = mock(ProcessingJob.class);
    when(succeeded.getStatus()).thenReturn(JobStatus.SUCCEEDED);
    when(jobService.latest(JobType.RECOGNITION, version.getId()))
        .thenReturn(Optional.of(succeeded));

    NotationStats needsReview = mock(NotationStats.class);
    when(needsReview.measureCount(version.getId())).thenReturn(12L);
    when(needsReview.uncertainCount(version.getId())).thenReturn(3L);
    assertThat(readiness(needsReview).snapshotOf(version))
        .isEqualTo(new Snapshot(Readiness.NEEDS_REVIEW, 3));

    NotationStats ready = mock(NotationStats.class);
    when(ready.measureCount(version.getId())).thenReturn(12L);
    when(ready.uncertainCount(version.getId())).thenReturn(0L);
    assertThat(readiness(ready).snapshotOf(version)).isEqualTo(new Snapshot(Readiness.READY, 0));
  }

  private ScoreVersionReadiness readiness(NotationStats stats) {
    StaticListableBeanFactory beans = new StaticListableBeanFactory();
    if (stats != null) {
      beans.addBean("notationStats", stats);
    }
    return new ScoreVersionReadiness(
        versions, jobService, beans.getBeanProvider(NotationStats.class));
  }
}
