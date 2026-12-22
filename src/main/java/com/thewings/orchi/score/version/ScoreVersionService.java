package com.thewings.orchi.score.version;

import com.thewings.orchi.common.error.ApiErrorCode;
import com.thewings.orchi.common.error.DatabaseConstraints;
import com.thewings.orchi.common.error.DomainException;
import com.thewings.orchi.common.error.HttpProblem;
import com.thewings.orchi.common.page.PageParams;
import com.thewings.orchi.jobs.JobService;
import com.thewings.orchi.jobs.JobType;
import com.thewings.orchi.org.access.OrgAccess;
import com.thewings.orchi.score.Readiness;
import com.thewings.orchi.score.Score;
import com.thewings.orchi.score.ScoreFile;
import com.thewings.orchi.score.ScoreFileRepository;
import com.thewings.orchi.score.ScoreLock;
import com.thewings.orchi.score.ScoreRepository;
import com.thewings.orchi.score.ScoreVersion;
import com.thewings.orchi.score.ScoreVersionReadiness;
import com.thewings.orchi.score.ScoreVersionRepository;
import com.thewings.orchi.score.VersionStatus;
import com.thewings.orchi.score.access.ScoreAccess;
import com.thewings.orchi.score.spi.VersionLifecycleHook;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Score version operations ({@code /score-versions} and {@code /scores/{scoreId}/...}).
 *
 * <p>Every mutating operation acquires {@link ScoreLock} as its first statement before reading or
 * checking version state. At most one {@code DRAFT} and at most one {@code ACTIVE} version exist
 * per score at any time.
 */
@Service
public class ScoreVersionService {

  private static final Sort NEWEST_FIRST = Sort.by(Sort.Order.desc("id"));
  private static final String ONE_DRAFT_INDEX = "ux_score_version_one_draft";

  private final ScoreRepository scores;
  private final ScoreVersionRepository versions;
  private final ScoreFileRepository files;
  private final ScoreLock scoreLock;
  private final OrgAccess orgAccess;
  private final ScoreAccess scoreAccess;
  private final ScoreVersionReadiness readiness;
  private final JobService jobService;
  private final ObjectProvider<VersionLifecycleHook> versionHooks;
  private final Clock clock;

  ScoreVersionService(
      ScoreRepository scores,
      ScoreVersionRepository versions,
      ScoreFileRepository files,
      ScoreLock scoreLock,
      OrgAccess orgAccess,
      ScoreAccess scoreAccess,
      ScoreVersionReadiness readiness,
      JobService jobService,
      ObjectProvider<VersionLifecycleHook> versionHooks,
      Clock clock) {
    this.scores = scores;
    this.versions = versions;
    this.files = files;
    this.scoreLock = scoreLock;
    this.orgAccess = orgAccess;
    this.scoreAccess = scoreAccess;
    this.readiness = readiness;
    this.jobService = jobService;
    this.versionHooks = versionHooks;
    this.clock = clock;
  }

  /**
   * Returns the {@code ACTIVE} version of {@code scoreId} ({@code VIEWER(소유 그룹)}).
   *
   * @throws DomainException {@code 404} when the score is not visible, its owning group is
   *     discarded, or no version has been published yet
   */
  @Transactional(readOnly = true)
  public ScoreVersionResponse getActiveVersion(UUID callerId, UUID scoreId) {
    Score score = findScore(scoreId);
    if (!orgAccess.canView(callerId, score.getGroupId())) {
      throw new DomainException(HttpProblem.NOT_FOUND);
    }
    ScoreVersion active =
        versions
            .findByScoreIdAndVersionStatus(scoreId, VersionStatus.ACTIVE)
            .orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
    return toResponse(active);
  }

  /** Returns a page of all versions of {@code scoreId}, newest first ({@code MANAGER(소유 그룹)}). */
  @Transactional(readOnly = true)
  public ScoreVersionPage listScoreVersions(UUID callerId, UUID scoreId, PageParams paging) {
    scoreAccess.requireManager(callerId, findScore(scoreId));
    Page<ScoreVersionResponse> page =
        versions.findByScoreId(scoreId, paging.toPageable(NEWEST_FIRST)).map(this::toResponse);
    return ScoreVersionPage.of(page);
  }

  /**
   * Creates a first {@code DRAFT} version or derives a {@code DRAFT} from the current {@code
   * ACTIVE} version ({@code MANAGER(소유 그룹)}).
   *
   * @throws DomainException {@code 409 DRAFT_ALREADY_OPEN} when a draft is already open; {@code 409
   *     BASE_VERSION_REQUIRED} when {@code baseVersionId} is omitted on a score that already has a
   *     non-discarded version; {@code 409 INVALID_BASE_VERSION} when {@code baseVersionId} is not
   *     the current {@code ACTIVE} version of {@code scoreId}
   */
  @Transactional
  public ScoreVersionResponse createScoreVersion(
      UUID callerId, UUID scoreId, ScoreVersionCreateRequest request) {
    Score score = scoreLock.acquire(scoreId);
    scoreAccess.requireManager(callerId, score);

    Optional<ScoreVersion> openDraft =
        versions.findByScoreIdAndVersionStatus(scoreId, VersionStatus.DRAFT);
    if (openDraft.isPresent()) {
      throw draftAlreadyOpen(openDraft.get());
    }

    UUID baseVersionId = request.baseVersionId();
    if (baseVersionId == null) {
      if (versions.existsByScoreIdAndVersionStatusNot(scoreId, VersionStatus.DISCARDED)) {
        throw new DomainException(ApiErrorCode.BASE_VERSION_REQUIRED);
      }
    } else {
      Optional<ScoreVersion> base = versions.findById(baseVersionId);
      if (base.isEmpty() || !base.get().getScoreId().equals(scoreId) || !base.get().isActive()) {
        throw new DomainException(ApiErrorCode.INVALID_BASE_VERSION);
      }
    }

    ScoreVersion created =
        new ScoreVersion(
            scoreId, baseVersionId, callerId, request.changeSummary(), clock.instant());
    try {
      versions.saveAndFlush(created);
    } catch (DataIntegrityViolationException exception) {
      if (DatabaseConstraints.violated(exception, ONE_DRAFT_INDEX)) {
        throw new DomainException(ApiErrorCode.DRAFT_ALREADY_OPEN);
      }
      throw exception;
    }

    if (baseVersionId != null) {
      copyScoreFileRows(baseVersionId, created.getId());
      versionHooks.orderedStream().forEach(hook -> hook.onDerived(baseVersionId, created.getId()));
    }
    return toResponse(created);
  }

  /** Returns the version ({@code VERSION_VIEWER(v)}). */
  @Transactional(readOnly = true)
  public ScoreVersionResponse getScoreVersion(UUID callerId, UUID versionId) {
    return toResponse(scoreAccess.requireVersionViewer(callerId, versionId));
  }

  /**
   * Updates {@code changeSummary} of a {@code DRAFT} version ({@code AUTHOR(v)}).
   *
   * @throws DomainException {@code 409 NOT_DRAFT} when the version is not a {@code DRAFT}
   */
  @Transactional
  public ScoreVersionResponse updateScoreVersion(
      UUID callerId, UUID versionId, ScoreVersionUpdateRequest request) {
    ScoreVersion version = scoreLock.acquireVersion(versionId);
    Score score = findScore(version.getScoreId());
    scoreAccess.requireAuthor(callerId, version, score);
    if (!version.isDraft()) {
      throw new DomainException(ApiErrorCode.NOT_DRAFT);
    }
    if (request.changeSummary() != null) {
      version.updateChangeSummary(request.changeSummary());
    }
    return toResponse(version);
  }

  /**
   * Publishes a {@code DRAFT} version as {@code ACTIVE} ({@code MANAGER(소유 그룹)}), superseding any
   * previous {@code ACTIVE} version, queuing an {@code ACCOMPANIMENT} job and invoking {@link
   * VersionLifecycleHook#onPublished}.
   *
   * @throws DomainException {@code 409 NOT_DRAFT} when the version is not a {@code DRAFT}; {@code
   *     409 VERSION_NOT_READY} when the version's readiness is {@code RECOGNIZING}; {@code 409
   *     STALE_BASE_VERSION} when its {@code baseVersionId} does not match the current {@code
   *     ACTIVE} version
   */
  @Transactional
  public ScoreVersionResponse publishScoreVersion(UUID callerId, UUID versionId) {
    ScoreVersion version = scoreLock.acquireVersion(versionId);
    Score score = findScore(version.getScoreId());
    scoreAccess.requireVersionManager(callerId, version, score);
    if (!version.isDraft()) {
      throw new DomainException(ApiErrorCode.NOT_DRAFT);
    }
    if (readiness.readinessOf(version) == Readiness.RECOGNIZING) {
      throw new DomainException(ApiErrorCode.VERSION_NOT_READY);
    }
    Optional<ScoreVersion> currentActive =
        versions.findByScoreIdAndVersionStatus(version.getScoreId(), VersionStatus.ACTIVE);
    UUID currentActiveId = currentActive.map(ScoreVersion::getId).orElse(null);
    if (!Objects.equals(version.getBaseVersionId(), currentActiveId)) {
      throw new DomainException(ApiErrorCode.STALE_BASE_VERSION);
    }

    Instant now = clock.instant();
    if (currentActive.isPresent()) {
      // Defensive: this normally cancels nothing. If the active version is the draft's base chain
      // root, the VERSION_NOT_READY check above already rejected publishing while it recognizes;
      // if it is a derived version, it cannot have RECOGNITION jobs (files cannot be registered).
      // Lock order: score lock -> job rows (cancelActive) -> version update.
      // The worker event path locks only the job row and must never take the score lock.
      jobService.cancelActive(
          currentActiveId, JobService.VERSION_SUPERSEDED, Set.of(JobType.RECOGNITION));
      // Partial unique index ux_score_version_one_active is checked per statement:
      // persist and flush SUPERSEDED before activating the new version.
      currentActive.get().supersede(now);
      versions.flush();
    }
    version.publish(callerId, now);
    versions.flush();

    jobService.submit(JobType.ACCOMPANIMENT, version.getId(), null);
    versionHooks
        .orderedStream()
        .forEach(hook -> hook.onPublished(currentActiveId, version.getId()));
    return toResponse(version);
  }

  /**
   * Discards a {@code DRAFT} version ({@code AUTHOR(v) ∨ ABOVE_AUTHOR(v)}) and cancels any active
   * jobs on it with {@link JobService#VERSION_DISCARDED}.
   *
   * @throws DomainException {@code 409 NOT_DRAFT} when the version is not a {@code DRAFT}
   */
  @Transactional
  public ScoreVersionResponse discardScoreVersion(UUID callerId, UUID versionId) {
    ScoreVersion version = scoreLock.acquireVersion(versionId);
    Score score = findScore(version.getScoreId());
    scoreAccess.requireDiscardPermission(callerId, version, score);
    if (!version.isDraft()) {
      throw new DomainException(ApiErrorCode.NOT_DRAFT);
    }
    // Lock order: score lock -> job rows (cancelActive) -> version update.
    // The worker event path locks only the job row and must never take the score lock.
    jobService.cancelActive(version.getId(), JobService.VERSION_DISCARDED);
    version.discard(clock.instant());
    versions.flush();
    return toResponse(version);
  }

  private void copyScoreFileRows(UUID baseVersionId, UUID derivedVersionId) {
    List<ScoreFile> baseFiles = files.findByVersionIdOrderByFileOrderAsc(baseVersionId);
    for (ScoreFile baseFile : baseFiles) {
      files.save(
          new ScoreFile(
              derivedVersionId,
              baseFile.getFileUri(),
              baseFile.getFileType(),
              baseFile.getFileOrder()));
    }
    files.flush();
  }

  private ScoreVersionResponse toResponse(ScoreVersion version) {
    return ScoreVersionResponse.of(version, readiness.snapshotOf(version));
  }

  private Score findScore(UUID scoreId) {
    return scores.findById(scoreId).orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
  }

  private static DomainException draftAlreadyOpen(ScoreVersion draft) {
    Map<String, Object> extensions = new LinkedHashMap<>();
    if (draft.getCreatedBy() != null) {
      extensions.put("draftCreatedBy", draft.getCreatedBy());
    }
    extensions.put("draftCreatedAt", draft.getCreatedAt());
    return new DomainException(ApiErrorCode.DRAFT_ALREADY_OPEN, extensions);
  }
}
