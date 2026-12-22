package com.thewings.orchi.score;

import com.thewings.orchi.common.id.Ids;
import com.thewings.orchi.common.id.UuidEntity;
import jakarta.persistence.AttributeOverride;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.util.Objects;
import java.util.UUID;

/** Performance part (voice) of a score, optionally tied to an instrument. Parts are not deleted. */
@Entity
@Table(name = "score_part")
@AttributeOverride(name = "id", column = @Column(name = "score_part_id"))
public class ScorePart extends UuidEntity {

  @Column(name = "score_id", nullable = false)
  private UUID scoreId;

  @Column(name = "instrument_id")
  private UUID instrumentId;

  @Column(name = "part_name", nullable = false)
  private String partName;

  /** For JPA. */
  protected ScorePart() {}

  /**
   * Creates a part.
   *
   * @param scoreId score the part belongs to
   * @param instrumentId instrument, or {@code null}
   * @param partName part name
   */
  public ScorePart(UUID scoreId, UUID instrumentId, String partName) {
    super(Ids.next());
    this.scoreId = Objects.requireNonNull(scoreId, "scoreId");
    this.instrumentId = instrumentId;
    this.partName = Objects.requireNonNull(partName, "partName");
  }

  public UUID getScoreId() {
    return scoreId;
  }

  public UUID getInstrumentId() {
    return instrumentId;
  }

  public String getPartName() {
    return partName;
  }

  /** Replaces the part name. */
  public void rename(String partName) {
    this.partName = Objects.requireNonNull(partName, "partName");
  }

  /**
   * Replaces the instrument.
   *
   * @param instrumentId the instrument, or {@code null} for none
   */
  public void changeInstrument(UUID instrumentId) {
    this.instrumentId = instrumentId;
  }
}
