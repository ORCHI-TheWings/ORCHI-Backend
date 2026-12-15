package com.thewings.orci.notation;

import com.thewings.orci.common.id.Ids;
import com.thewings.orci.common.id.UuidEntity;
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
 * <p>{@code playbackDataRef} is set only while the part is {@code AVAILABLE}.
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
   * Creates an accompaniment part without playback data.
   *
   * @param versionId score version
   * @param scorePartId accompanied part
   * @param availabilityStatus playback availability
   */
  public AccompanimentPart(
      UUID versionId, UUID scorePartId, AvailabilityStatus availabilityStatus) {
    super(Ids.next());
    this.versionId = Objects.requireNonNull(versionId, "versionId");
    this.scorePartId = Objects.requireNonNull(scorePartId, "scorePartId");
    this.availabilityStatus = Objects.requireNonNull(availabilityStatus, "availabilityStatus");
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
}
