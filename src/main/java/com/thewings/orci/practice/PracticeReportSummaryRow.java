package com.thewings.orci.practice;

import java.util.UUID;

/**
 * Lightweight projection of a {@link PracticeReport} carrying only the columns needed for a
 * session's result summary (avoiding loading the {@code coverage_payload} column).
 *
 * @param sessionId summarized session
 * @param summaryPayload per-metric summary as JSON object text
 * @param problemRanges ranges to practise again as JSON object text
 */
public record PracticeReportSummaryRow(
    UUID sessionId, String summaryPayload, String problemRanges) {}
