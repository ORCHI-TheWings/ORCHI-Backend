package com.thewings.orchi.practice;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Schema {@code PracticeSessionEndResult}: response of {@code POST
 * /practice-sessions/{sessionId}/end}.
 *
 * @param session closed practice session
 * @param report generated report, or {@code null} when the session has no runs
 */
@Schema(name = "PracticeSessionEndResult")
public record PracticeSessionEndResultResponse(
    PracticeSessionResponse session, PracticeReportResponse report) {}
