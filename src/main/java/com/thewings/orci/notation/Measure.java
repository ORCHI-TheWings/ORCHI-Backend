package com.thewings.orci.notation;

import com.thewings.orci.common.id.Ids;
import com.thewings.orci.common.id.UuidEntity;
import jakarta.persistence.AttributeOverride;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * Measure of one part in one score version, produced by recognition.
 *
 * <p>{@code stableKey} matches the same measure across versions. {@code sourcePosition} is JSON
 * object text stored as {@code jsonb}.
 */
@Entity
@Table(name = "measure")
@AttributeOverride(name = "id", column = @Column(name = "measure_id"))
public class Measure extends UuidEntity {

  @Column(name = "version_id", nullable = false)
  private UUID versionId;

  @Column(name = "score_part_id", nullable = false)
  private UUID scorePartId;

  @Column(name = "stable_key", nullable = false)
  private String stableKey;

  @Column(name = "display_number", nullable = false)
  private String displayNumber;

  @Column(name = "play_order", nullable = false)
  private int playOrder;

  @Column(name = "is_excluded", nullable = false)
  private boolean excluded;

  @JdbcTypeCode(SqlTypes.JSON)
  @Column(name = "source_position")
  private String sourcePosition;

  /** For JPA. */
  protected Measure() {}

  /**
   * Creates an included measure.
   *
   * @param versionId score version
   * @param scorePartId part
   * @param stableKey key that matches the measure across versions
   * @param displayNumber measure number as displayed
   * @param playOrder position in the default playing order
   * @param sourcePosition file, page and pixel area in the original score as JSON object text, or
   *     {@code null} when the position was never stored
   */
  public Measure(
      UUID versionId,
      UUID scorePartId,
      String stableKey,
      String displayNumber,
      int playOrder,
      String sourcePosition) {
    super(Ids.next());
    this.versionId = Objects.requireNonNull(versionId, "versionId");
    this.scorePartId = Objects.requireNonNull(scorePartId, "scorePartId");
    this.stableKey = Objects.requireNonNull(stableKey, "stableKey");
    this.displayNumber = Objects.requireNonNull(displayNumber, "displayNumber");
    this.playOrder = playOrder;
    this.excluded = false;
    this.sourcePosition = sourcePosition;
  }

  public UUID getVersionId() {
    return versionId;
  }

  public UUID getScorePartId() {
    return scorePartId;
  }

  public String getStableKey() {
    return stableKey;
  }

  public String getDisplayNumber() {
    return displayNumber;
  }

  public int getPlayOrder() {
    return playOrder;
  }

  public boolean isExcluded() {
    return excluded;
  }

  /** Returns the stored JSON object text, or {@code null} when the position was never stored. */
  public String getSourcePosition() {
    return sourcePosition;
  }

  /** Marks this measure as excluded from default practice playback. */
  public void exclude() {
    this.excluded = true;
  }

  /** Restores this measure to default practice playback. */
  public void include() {
    this.excluded = false;
  }
}
