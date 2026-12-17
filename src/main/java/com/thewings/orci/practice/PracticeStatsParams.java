package com.thewings.orci.practice;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;

/**
 * Query parameters {@code from} and {@code to} of {@code GET /users/{userId}/practice-stats}.
 *
 * @param from inclusive start date in {@code User.timezone}
 * @param to inclusive end date in {@code User.timezone}
 */
@ValidPracticeStatsRange
public record PracticeStatsParams(
    @Schema(description = "시작 날짜 (User.timezone 기준)", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
        LocalDate from,
    @Schema(description = "끝 날짜 (User.timezone 기준)", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
        LocalDate to) {}
