package com.thewings.orchi.notation;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import java.util.Map;

/**
 * Body of {@code POST /measures/{measureId}/music-elements}. Only {@code SYMBOL} elements may be
 * added by users.
 *
 * @param elementType must be {@code SYMBOL}
 * @param beatOffset position within the measure
 * @param duration symbol duration
 * @param valuePayload symbol value JSON object
 * @param sourcePosition original page and coordinate JSON object
 */
@Schema(name = "MusicElementCreateRequest")
public record MusicElementCreateRequest(
    @NotNull @SymbolOnly @Schema(allowableValues = "SYMBOL") ElementType elementType,
    @NotNull Double beatOffset,
    @NotNull Double duration,
    @NotNull Map<String, Object> valuePayload,
    @NotNull Map<String, Object> sourcePosition) {}
