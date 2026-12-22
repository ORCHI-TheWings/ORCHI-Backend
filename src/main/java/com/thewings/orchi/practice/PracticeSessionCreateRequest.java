package com.thewings.orchi.practice;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;

/**
 * Body of {@code POST /users/{userId}/practice-sessions}.
 *
 * @param sessionId client-generated UUIDv7 idempotency key
 * @param versionId active and {@code READY} score version
 * @param scorePartId part of that score on which the user is evaluated
 * @param rangeSnapshot selected practice range JSON object
 * @param bpm tempo in beats per minute
 * @param judgmentSnapshot judgment criteria JSON object
 * @param accompanimentSnapshot accompaniment settings JSON object
 * @param startedAt client start timestamp with required offset
 */
@Schema(name = "PracticeSessionCreateRequest")
public record PracticeSessionCreateRequest(
    @NotNull @UuidV7Id UUID sessionId,
    @NotNull UUID versionId,
    @NotNull UUID scorePartId,
    @NotNull @FiniteNumbers Map<String, Object> rangeSnapshot,
    @NotNull @Finite @Positive Double bpm,
    @NotNull @FiniteNumbers Map<String, Object> judgmentSnapshot,
    @NotNull @FiniteNumbers Map<String, Object> accompanimentSnapshot,
    @NotNull OffsetDateTime startedAt) {}
