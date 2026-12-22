package com.thewings.orchi.practice;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import java.time.OffsetDateTime;

/**
 * Body of {@code POST /practice-sessions/{sessionId}/end}.
 *
 * @param status closing status, {@code ENDED} or {@code ABORTED}
 * @param endedAt client end timestamp with required offset; required when {@code status} is {@code
 *     ENDED}
 */
@Schema(name = "PracticeSessionEndRequest")
@ValidSessionEndRequest
public record PracticeSessionEndRequest(
    @NotNull @EndSessionStatus @Schema(allowableValues = {"ENDED", "ABORTED"}) SessionStatus status,
    OffsetDateTime endedAt) {}
