package com.thewings.orci.practice;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Schema {@code JudgmentCounts}: number of feedback entries per {@link JudgmentStatus}, over all
 * metric types. Every status is always present.
 *
 * @param within entries judged {@code WITHIN}
 * @param outOfRange entries judged {@code OUT_OF_RANGE}
 * @param missed entries judged {@code MISSED}
 * @param deferred entries judged {@code DEFERRED}
 * @param unsupported entries judged {@code UNSUPPORTED}
 * @param notEvaluated entries judged {@code NOT_EVALUATED}
 */
@Schema(name = "JudgmentCounts")
public record JudgmentCountsResponse(
    @JsonProperty("WITHIN") long within,
    @JsonProperty("OUT_OF_RANGE") long outOfRange,
    @JsonProperty("MISSED") long missed,
    @JsonProperty("DEFERRED") long deferred,
    @JsonProperty("UNSUPPORTED") long unsupported,
    @JsonProperty("NOT_EVALUATED") long notEvaluated) {}
