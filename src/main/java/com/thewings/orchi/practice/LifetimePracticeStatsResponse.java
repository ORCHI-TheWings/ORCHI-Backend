package com.thewings.orchi.practice;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Schema {@code LifetimePracticeStats}: total credited practice time across all sessions of a user.
 *
 * @param totalSeconds sum of {@code creditedSeconds} across all sessions of the user ({@code 0}
 *     when none)
 */
@Schema(name = "LifetimePracticeStats")
public record LifetimePracticeStatsResponse(long totalSeconds) {}
