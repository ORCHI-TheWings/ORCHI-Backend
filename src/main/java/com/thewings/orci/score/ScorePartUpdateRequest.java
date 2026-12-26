package com.thewings.orci.score;

import com.fasterxml.jackson.annotation.JsonIgnore;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.UUID;

/**
 * Body of {@code PATCH /score-parts/{scorePartId}}. Only the fields present change.
 *
 * <p>{@code instrumentId} may be sent as {@code null} to remove the instrument, so an absent field
 * must be told apart from an explicit {@code null}. A record cannot do that; this class records
 * whether JSON deserialization called {@link #setInstrumentId}.
 */
@Schema(name = "ScorePartUpdateRequest")
public final class ScorePartUpdateRequest {

  @Pattern(regexp = "(?s).*\\S.*", message = "must not be blank")
  @Size(max = 100)
  private String partName;

  private UUID instrumentId;

  private boolean instrumentIdPresent;

  /** Returns the new part name, or {@code null} when it is not to change. */
  public String getPartName() {
    return partName;
  }

  /**
   * Sets the new part name, dropping the whitespace around it, so that validation sees the name to
   * be stored; not blank.
   */
  public void setPartName(String partName) {
    this.partName = partName == null ? null : partName.strip();
  }

  /**
   * Returns the new instrument; {@code null} means none when {@link #isInstrumentIdPresent} and no
   * change otherwise.
   */
  public UUID getInstrumentId() {
    return instrumentId;
  }

  /**
   * Sets the new instrument and marks the field as present.
   *
   * @param instrumentId a seeded instrument, or {@code null} to remove the instrument
   */
  public void setInstrumentId(UUID instrumentId) {
    this.instrumentId = instrumentId;
    this.instrumentIdPresent = true;
  }

  /** Reports whether the body had an {@code instrumentId} field, {@code null} included. */
  @JsonIgnore
  public boolean isInstrumentIdPresent() {
    return instrumentIdPresent;
  }
}
