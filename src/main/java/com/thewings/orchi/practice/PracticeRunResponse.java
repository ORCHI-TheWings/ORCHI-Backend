package com.thewings.orchi.practice;

import com.thewings.orchi.common.json.JsonPayloads;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Schema {@code PracticeRun}: one immutable finished run inside a practice session.
 *
 * @param runId server-generated run identifier
 * @param sessionId owning practice session
 * @param runNumber run number within the session
 * @param rangeSnapshot range actually played as JSON object
 * @param startedAt start time in UTC
 * @param endedAt end time in UTC
 */
@Schema(name = "PracticeRun")
public record PracticeRunResponse(
    UUID runId,
    UUID sessionId,
    int runNumber,
    Map<String, Object> rangeSnapshot,
    Instant startedAt,
    Instant endedAt) {

  /** Maps a persisted {@link PracticeRun} entity to its API response. */
  public static PracticeRunResponse of(PracticeRun run, JsonPayloads jsonPayloads) {
    return new PracticeRunResponse(
        run.getId(),
        run.getSessionId(),
        run.getRunNumber(),
        jsonPayloads.read(run.getRangeSnapshot()),
        run.getStartedAt(),
        run.getEndedAt());
  }
}
