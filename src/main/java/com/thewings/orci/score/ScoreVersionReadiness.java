package com.thewings.orci.score;

import com.thewings.orci.jobs.JobService;
import com.thewings.orci.jobs.JobStatus;
import com.thewings.orci.jobs.JobType;
import com.thewings.orci.score.spi.NotationStats;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Read model that computes {@link Readiness} and {@code uncertainElementCount} for a {@link
 * ScoreVersion}.
 *
 * <p>Computed for {@code DRAFT} and {@code ACTIVE} versions only; {@code SUPERSEDED} and {@code
 * DISCARDED} versions have {@code null} readiness and count.
 *
 * <ol>
 *   <li>If the latest {@code RECOGNITION} job on the version or on the root of its {@code
 *       baseVersionId} chain is {@code QUEUED} or {@code RUNNING} → {@link Readiness#RECOGNIZING}.
 *   <li>Else if {@link NotationStats#measureCount} &gt; 0 → {@link Readiness#NEEDS_REVIEW} when
 *       {@link NotationStats#uncertainCount} &gt; 0, otherwise {@link Readiness#READY}.
 *   <li>Otherwise → {@link Readiness#READ_ONLY}.
 * </ol>
 */
@Component
@Transactional(readOnly = true)
public class ScoreVersionReadiness {

  private final ScoreVersionRepository versions;
  private final JobService jobService;
  private final ObjectProvider<NotationStats> notationStats;

  ScoreVersionReadiness(
      ScoreVersionRepository versions,
      JobService jobService,
      ObjectProvider<NotationStats> notationStats) {
    this.versions = versions;
    this.jobService = jobService;
    this.notationStats = notationStats;
  }

  /**
   * Computed readiness snapshot of a version.
   *
   * @param readiness readiness enum, or {@code null} for {@code SUPERSEDED}/{@code DISCARDED}
   * @param uncertainElementCount count of {@code UNCERTAIN} elements, or {@code null} for {@code
   *     SUPERSEDED}/{@code DISCARDED}
   */
  public record Snapshot(Readiness readiness, Integer uncertainElementCount) {

    /**
     * Snapshot for versions that do not expose readiness ({@code SUPERSEDED}, {@code DISCARDED}).
     */
    public static final Snapshot NONE = new Snapshot(null, null);
  }

  /** Computes the readiness and uncertain-element count of {@code version}. */
  public Snapshot snapshotOf(ScoreVersion version) {
    if (!version.isDraft() && !version.isActive()) {
      return Snapshot.NONE;
    }
    NotationStats stats = notationStats.getIfAvailable();
    long measureCount = stats == null ? 0L : stats.measureCount(version.getId());
    long uncertainCount = stats == null ? 0L : stats.uncertainCount(version.getId());

    UUID rootVersionId = findBaseChainRoot(version);
    boolean recognizing =
        isRecognizing(version.getId())
            || (!rootVersionId.equals(version.getId()) && isRecognizing(rootVersionId));

    Readiness readiness;
    if (recognizing) {
      readiness = Readiness.RECOGNIZING;
    } else if (measureCount > 0L) {
      readiness = uncertainCount > 0L ? Readiness.NEEDS_REVIEW : Readiness.READY;
    } else {
      readiness = Readiness.READ_ONLY;
    }
    return new Snapshot(readiness, Math.toIntExact(uncertainCount));
  }

  /** Returns the computed {@link Readiness} of {@code version}, or {@code null} when hidden. */
  public Readiness readinessOf(ScoreVersion version) {
    return snapshotOf(version).readiness();
  }

  private boolean isRecognizing(UUID versionId) {
    return jobService
        .latest(JobType.RECOGNITION, versionId)
        .map(job -> job.getStatus() == JobStatus.QUEUED || job.getStatus() == JobStatus.RUNNING)
        .orElse(false);
  }

  private UUID findBaseChainRoot(ScoreVersion version) {
    ScoreVersion current = version;
    Set<UUID> visited = new HashSet<>();
    visited.add(current.getId());
    while (current.getBaseVersionId() != null) {
      UUID nextId = current.getBaseVersionId();
      if (!visited.add(nextId)) {
        break;
      }
      Optional<ScoreVersion> base = versions.findById(nextId);
      if (base.isEmpty()) {
        break;
      }
      current = base.get();
    }
    return current.getId();
  }
}
