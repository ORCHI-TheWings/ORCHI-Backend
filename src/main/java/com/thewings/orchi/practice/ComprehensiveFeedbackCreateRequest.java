package com.thewings.orchi.practice;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.Map;
import java.util.UUID;

/**
 * One feedback entry inside {@link PracticeRunCreateRequest#comprehensiveFeedbacks()}.
 *
 * @param measureId measure belonging to the session's version
 * @param elementId optional element belonging to {@code measureId}
 * @param metricType UPPER_SNAKE metric name
 * @param basisSnapshot evaluation criteria JSON object
 * @param observationPayload analyzer observation JSON object
 * @param judgmentStatus analyzer judgment
 * @param confidence confidence value
 * @param analyzerVersion client analyzer algorithm version
 */
@Schema(name = "ComprehensiveFeedbackCreateRequest")
public record ComprehensiveFeedbackCreateRequest(
    @NotNull UUID measureId,
    UUID elementId,
    @NotBlank @Pattern(regexp = "^[A-Z][A-Z0-9_]*$") String metricType,
    @NotNull @FiniteNumbers Map<String, Object> basisSnapshot,
    @NotNull @FiniteNumbers Map<String, Object> observationPayload,
    @NotNull JudgmentStatus judgmentStatus,
    @NotNull @Finite Double confidence,
    @NotBlank String analyzerVersion) {}
