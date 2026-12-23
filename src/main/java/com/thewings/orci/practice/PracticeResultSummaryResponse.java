package com.thewings.orci.practice;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Schema {@code PracticeResultSummary}: result of a closed practice session, derived from its
 * {@link PracticeReport}.
 *
 * @param accuracy unrounded {@code WITHIN / (WITHIN + OUT_OF_RANGE + MISSED)}, or {@code null} when
 *     no entry has one of these statuses
 * @param judgmentCounts feedback entries per judgment status
 * @param problemMeasureCount measures with at least one {@code OUT_OF_RANGE} or {@code MISSED}
 *     entry
 * @param problemRangeCount contiguous ranges of such measures
 */
@Schema(name = "PracticeResultSummary")
public record PracticeResultSummaryResponse(
    Double accuracy,
    JudgmentCountsResponse judgmentCounts,
    int problemMeasureCount,
    int problemRangeCount) {}
