package com.thewings.orchi.notation;

import com.thewings.orchi.common.id.Ids;
import com.thewings.orchi.common.id.UuidEntity;
import jakarta.persistence.AttributeOverride;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.util.Objects;
import java.util.UUID;

/**
 * Accompaniment playback of one part of a score version.
 *
 * <p>A part is {@code AVAILABLE} exactly when it has a {@code playbackDataRef}; every other status
 * has none. The constructor enforces this, and so does a CHECK constraint in the database.
 */
@Entity
@Table(name = "accompaniment_part")
@AttributeOverride(name = "id", column = @Column(name = "accompaniment_id"))
public class AccompanimentPart extends UuidEntity {

  @Column(name = "version_id", nullable = false)
  private UUID versionId;

  @Column(name = "score_part_id", nullable = false)
  private UUID scorePartId;

  @Column(name = "playback_data_ref")
  private String playbackDataRef;

  @Enumerated(EnumType.STRING)
  @Column(name = "availability_status", nullable = false)
  private AvailabilityStatus availabilityStatus;

  /** For JPA. */
  protected AccompanimentPart() {}

  /**
   * Creates an accompaniment part.
   *
   * @param versionId score version
   * @param scorePartId accompanied part
   * @param availabilityStatus playback availability
   * @param playbackDataRef object key of the playback data: required for {@code AVAILABLE}, {@code
   *     null} otherwise
   * @throws IllegalArgumentException if the status and the reference do not match
   */
  public AccompanimentPart(
      UUID versionId,
      UUID scorePartId,
      AvailabilityStatus availabilityStatus,
      String playbackDataRef) {
    super(Ids.next());
    this.versionId = Objects.requireNonNull(versionId, "versionId");
    this.scorePartId = Objects.requireNonNull(scorePartId, "scorePartId");
    applyPlayback(availabilityStatus, playbackDataRef);
  }

  /**
   * Sets the status and the playback reference together, so that the part is {@code AVAILABLE}
   * exactly when it has a reference. Every change of either field goes through here.
   */
  private void applyPlayback(AvailabilityStatus status, String ref) {
    Objects.requireNonNull(status, "availabilityStatus");
    if (status == AvailabilityStatus.AVAILABLE) {
      if (ref == null || ref.isBlank()) {
        throw new IllegalArgumentException("AVAILABLE requires a playbackDataRef");
      }
    } else if (ref != null) {
      throw new IllegalArgumentException(status + " must not have a playbackDataRef");
    }
    this.availabilityStatus = status;
    this.playbackDataRef = ref;
  }

  public UUID getVersionId() {
    return versionId;
  }

  public UUID getScorePartId() {
    return scorePartId;
  }

  public String getPlaybackDataRef() {
    return playbackDataRef;
  }

  public AvailabilityStatus getAvailabilityStatus() {
    return availabilityStatus;
  }

  /** Reports whether playback data is available for download. */
  public boolean isAvailable() {
    return availabilityStatus == AvailabilityStatus.AVAILABLE;
  }
}
