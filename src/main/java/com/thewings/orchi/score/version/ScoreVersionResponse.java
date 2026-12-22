package com.thewings.orchi.score.version;

import com.thewings.orchi.score.Readiness;
import com.thewings.orchi.score.ScoreVersion;
import com.thewings.orchi.score.ScoreVersionReadiness.Snapshot;
import com.thewings.orchi.score.VersionStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

/**
 * Schema {@code ScoreVersion}: a version of a score with its computed readiness read model.
 *
 * @param versionId the version
 * @param scoreId the owning score
 * @param baseVersionId version this one was derived from, or {@code null}
 * @param createdBy author user ID, or {@code null}
 * @param publishedBy publisher user ID, or {@code null}
 * @param versionStatus lifecycle status
 * @param createdAt creation timestamp in UTC
 * @param changeSummary optional summary of changes
 * @param readiness computed readiness for {@code DRAFT}/{@code ACTIVE}, or {@code null}
 * @param uncertainElementCount count of {@code UNCERTAIN} elements for {@code DRAFT}/{@code
 *     ACTIVE}, or {@code null}
 */
@Schema(name = "ScoreVersion")
public record ScoreVersionResponse(
    UUID versionId,
    UUID scoreId,
    UUID baseVersionId,
    UUID createdBy,
    UUID publishedBy,
    VersionStatus versionStatus,
    Instant createdAt,
    String changeSummary,
    Readiness readiness,
    Integer uncertainElementCount) {

  /** Returns the response of {@code version} combined with its readiness {@code snapshot}. */
  public static ScoreVersionResponse of(ScoreVersion version, Snapshot snapshot) {
    return new ScoreVersionResponse(
        version.getId(),
        version.getScoreId(),
        version.getBaseVersionId(),
        version.getCreatedBy(),
        version.getPublishedBy(),
        version.getVersionStatus(),
        version.getCreatedAt(),
        version.getChangeSummary(),
        snapshot.readiness(),
        snapshot.uncertainElementCount());
  }
}
