package com.thewings.orci.practice;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Schema {@code PracticeSession}: one user's practice session on a score version and part.
 *
 * @param sessionId client-generated UUIDv7 session identifier
 * @param userId practising user
 * @param versionId score version fixed at start
 * @param scorePartId evaluated score part
 * @param rangeSnapshot selected practice range JSON object
 * @param bpm tempo in beats per minute
 * @param judgmentSnapshot judgment criteria JSON object
 * @param accompanimentSnapshot accompaniment settings JSON object
 * @param startedAt start time in UTC
 * @param endedAt end time in UTC, or {@code null} while in progress or aborted without runs
 * @param sessionStatus current session status
 * @param creditedSeconds credited practice duration in seconds
 * @param resultSummary result derived from the session's report, or {@code null} when there is no
 *     report or it was stored without a problem measure count
 * @param rangeDisplayNumbers display numbers of the practice range, or {@code null} when {@code
 *     rangeSnapshot} does not identify two measures of the session's version and part
 */
@Schema(name = "PracticeSession")
public record PracticeSessionResponse(
    UUID sessionId,
    UUID userId,
    UUID versionId,
    UUID scorePartId,
    Map<String, Object> rangeSnapshot,
    double bpm,
    Map<String, Object> judgmentSnapshot,
    Map<String, Object> accompanimentSnapshot,
    Instant startedAt,
    Instant endedAt,
    SessionStatus sessionStatus,
    long creditedSeconds,
    PracticeResultSummaryResponse resultSummary,
    RangeDisplayNumbersResponse rangeDisplayNumbers) {}
