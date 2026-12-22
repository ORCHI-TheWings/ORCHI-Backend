package com.thewings.orchi.notation.accompaniment;

import com.thewings.orchi.common.storage.PresignedDownload;
import com.thewings.orchi.notation.AccompanimentPart;
import com.thewings.orchi.notation.AvailabilityStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.net.URI;
import java.time.Instant;
import java.util.UUID;

/**
 * Schema {@code AccompanimentPart}: accompaniment playback availability and presigned download URL
 * for one part of a score version.
 *
 * @param accompanimentId the accompaniment part
 * @param versionId the score version
 * @param scorePartId the accompanied part
 * @param playbackDataRef object storage key of playback data, present only when {@code AVAILABLE}
 * @param availabilityStatus playback availability
 * @param downloadUrl presigned GET URL, present only when {@code AVAILABLE}
 * @param downloadUrlExpiresAt download URL expiration timestamp in UTC, present only when {@code
 *     AVAILABLE}
 */
@Schema(name = "AccompanimentPart")
public record AccompanimentPartResponse(
    UUID accompanimentId,
    UUID versionId,
    UUID scorePartId,
    String playbackDataRef,
    AvailabilityStatus availabilityStatus,
    URI downloadUrl,
    Instant downloadUrlExpiresAt) {

  /** Builds a response from {@code part} and an optional presigned {@code download}. */
  public static AccompanimentPartResponse of(AccompanimentPart part, PresignedDownload download) {
    return new AccompanimentPartResponse(
        part.getId(),
        part.getVersionId(),
        part.getScorePartId(),
        part.getPlaybackDataRef(),
        part.getAvailabilityStatus(),
        download == null ? null : download.url(),
        download == null ? null : download.expiresAt());
  }
}
