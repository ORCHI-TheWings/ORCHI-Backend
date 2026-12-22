package com.thewings.orchi.practice;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/**
 * Body of {@code POST /practice-sessions/{sessionId}/practice-runs}.
 *
 * @param runNumber 1-based run number unique within the session (idempotency key)
 * @param rangeSnapshot range actually played as JSON object
 * @param startedAt client start timestamp with required offset
 * @param endedAt client end timestamp with required offset
 * @param comprehensiveFeedbacks analyzer feedback entries recorded for this run
 */
@Schema(name = "PracticeRunCreateRequest")
public record PracticeRunCreateRequest(
    @NotNull @Positive Integer runNumber,
    @NotNull @FiniteNumbers Map<String, Object> rangeSnapshot,
    @NotNull OffsetDateTime startedAt,
    @NotNull OffsetDateTime endedAt,
    @NotNull List<@Valid @NotNull ComprehensiveFeedbackCreateRequest> comprehensiveFeedbacks) {}
