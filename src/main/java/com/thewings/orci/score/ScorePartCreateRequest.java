package com.thewings.orci.score;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.UUID;

/**
 * Body of {@code POST /scores/{scoreId}/score-parts} ({@code addPart(part_name, instrument?)}).
 *
 * @param partName part name, unique in the score; stored without the whitespace around it
 * @param instrumentId a seeded instrument, or {@code null} for none
 */
public record ScorePartCreateRequest(
    @NotBlank @Size(max = 100) String partName, UUID instrumentId) {

  /** Drops the whitespace around the name, so that validation sees the name to be stored. */
  public ScorePartCreateRequest {
    if (partName != null) {
      partName = partName.strip();
    }
  }
}
