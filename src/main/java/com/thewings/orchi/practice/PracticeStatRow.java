package com.thewings.orchi.practice;

import java.time.Instant;

/**
 * Lightweight projection of a {@link PracticeSession} carrying only the columns needed for
 * practice-time statistics aggregation (avoiding loading {@code jsonb} snapshot columns).
 *
 * @param startedAt session start timestamp in UTC
 * @param creditedSeconds credited practice duration in seconds
 */
public record PracticeStatRow(Instant startedAt, long creditedSeconds) {}
