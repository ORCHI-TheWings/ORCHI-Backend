package com.thewings.orchi.score;

import jakarta.validation.constraints.NotBlank;
import java.util.UUID;

/**
 * Body of {@code POST /scores/{scoreId}/score-parts} ({@code addPart(part_name, instrument?)}).
 *
 * @param partName part name
 * @param instrumentId a seeded instrument, or {@code null} for none
 */
public record ScorePartCreateRequest(@NotBlank String partName, UUID instrumentId) {}
