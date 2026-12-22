package com.thewings.orchi.score;

import com.thewings.orchi.common.id.Ids;
import com.thewings.orchi.common.id.UuidEntity;
import jakarta.persistence.AttributeOverride;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Version of a score: {@code DRAFT}, then {@code ACTIVE}, then {@code SUPERSEDED}; or {@code
 * DISCARDED}.
 *
 * <p>The database allows at most one {@code DRAFT} per score. A version with a {@code
 * baseVersionId} is derived from that version.
 */
@Entity
@Table(name = "score_version")
@AttributeOverride(name = "id", column = @Column(name = "version_id"))
public class ScoreVersion extends UuidEntity {

  @Column(name = "score_id", nullable = false)
  private UUID scoreId;

  @Column(name = "base_version_id")
  private UUID baseVersionId;

  @Column(name = "created_by")
  private UUID createdBy;

  @Column(name = "published_by")
  private UUID publishedBy;

  @Enumerated(EnumType.STRING)
  @Column(name = "version_status", nullable = false)
  private VersionStatus versionStatus;

  @Column(name = "created_at", nullable = false)
  private Instant createdAt;

  @Column(name = "change_summary")
  private String changeSummary;

  @Column(name = "status_changed_at", nullable = false)
  private Instant statusChangedAt;

  /** For JPA. */
  protected ScoreVersion() {}

  /**
   * Creates a draft.
   *
   * @param scoreId score the version belongs to
   * @param baseVersionId version this one is derived from, or {@code null} for a first version
   * @param createdBy author, or {@code null}
   * @param changeSummary summary of the changes, or {@code null}
   * @param now creation time, also recorded as the start of the {@code DRAFT} status
   */
  public ScoreVersion(
      UUID scoreId, UUID baseVersionId, UUID createdBy, String changeSummary, Instant now) {
    super(Ids.next());
    this.scoreId = Objects.requireNonNull(scoreId, "scoreId");
    this.baseVersionId = baseVersionId;
    this.createdBy = createdBy;
    this.changeSummary = changeSummary;
    this.versionStatus = VersionStatus.DRAFT;
    this.createdAt = Objects.requireNonNull(now, "now");
    this.statusChangedAt = now;
  }

  public UUID getScoreId() {
    return scoreId;
  }

  public UUID getBaseVersionId() {
    return baseVersionId;
  }

  public UUID getCreatedBy() {
    return createdBy;
  }

  public UUID getPublishedBy() {
    return publishedBy;
  }

  public VersionStatus getVersionStatus() {
    return versionStatus;
  }

  public Instant getCreatedAt() {
    return createdAt;
  }

  public String getChangeSummary() {
    return changeSummary;
  }

  public Instant getStatusChangedAt() {
    return statusChangedAt;
  }

  /** Reports whether this version is an open {@code DRAFT}. */
  public boolean isDraft() {
    return versionStatus == VersionStatus.DRAFT;
  }

  /** Reports whether this version is the {@code ACTIVE} version. */
  public boolean isActive() {
    return versionStatus == VersionStatus.ACTIVE;
  }

  /** Reports whether this version was derived from a base version. */
  public boolean isDerived() {
    return baseVersionId != null;
  }

  /** Updates the draft's change summary. */
  public void updateChangeSummary(String changeSummary) {
    this.changeSummary = changeSummary;
  }

  /** Publishes this version as {@code ACTIVE}, recording the publisher and transition time. */
  public void publish(UUID publishedBy, Instant now) {
    this.versionStatus = VersionStatus.ACTIVE;
    this.publishedBy = Objects.requireNonNull(publishedBy, "publishedBy");
    this.statusChangedAt = Objects.requireNonNull(now, "now");
  }

  /** Marks this previously active version as {@code SUPERSEDED}. */
  public void supersede(Instant now) {
    this.versionStatus = VersionStatus.SUPERSEDED;
    this.statusChangedAt = Objects.requireNonNull(now, "now");
  }

  /** Marks this version as {@code DISCARDED}, recording the transition time. */
  public void discard(Instant now) {
    this.versionStatus = VersionStatus.DISCARDED;
    this.statusChangedAt = Objects.requireNonNull(now, "now");
  }
}
