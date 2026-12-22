package com.thewings.orchi.support;

import com.thewings.orchi.notation.AccompanimentPart;
import com.thewings.orchi.notation.AvailabilityStatus;
import com.thewings.orchi.notation.accompaniment.AccompanimentPartRepository;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;

/**
 * Test-only helper for seeding {@link AccompanimentPart} rows (and optional playback objects in
 * MinIO) without exposing write endpoints (Contract C8).
 */
public final class AccompanimentFixtures {

  private static final byte[] DEFAULT_PLAYBACK_BYTES =
      "MThd\0\0\0\6\0\1\0\1\0\140".getBytes(StandardCharsets.ISO_8859_1);
  private static final String DEFAULT_CONTENT_TYPE = "audio/midi";

  private final AccompanimentPartRepository accompanimentParts;
  private final StorageFixtures storage;

  /** Creates fixtures backed only by {@code accompanimentParts}. */
  public AccompanimentFixtures(AccompanimentPartRepository accompanimentParts) {
    this(accompanimentParts, null);
  }

  /**
   * Creates fixtures backed by {@code accompanimentParts} and {@code storage}; when {@code storage}
   * is provided, {@code AVAILABLE} rows also upload playback bytes to MinIO under their {@code
   * playbackDataRef}.
   */
  public AccompanimentFixtures(
      AccompanimentPartRepository accompanimentParts, StorageFixtures storage) {
    this.accompanimentParts = Objects.requireNonNull(accompanimentParts, "accompanimentParts");
    this.storage = storage;
  }

  /**
   * Inserts an accompaniment part for {@code (versionId, scorePartId)} with {@code status}. When
   * {@code status == AVAILABLE}, generates a default {@code playbackDataRef} key (and uploads
   * minimal MIDI bytes if {@code storage} was supplied).
   */
  public AccompanimentPart seed(UUID versionId, UUID scorePartId, AvailabilityStatus status) {
    Objects.requireNonNull(versionId, "versionId");
    Objects.requireNonNull(scorePartId, "scorePartId");
    Objects.requireNonNull(status, "status");
    String playbackDataRef =
        status == AvailabilityStatus.AVAILABLE
            ? "accompaniment/%s/%s.mid".formatted(versionId, scorePartId)
            : null;
    return seed(versionId, scorePartId, status, playbackDataRef);
  }

  /**
   * Inserts an accompaniment part with an explicit {@code playbackDataRef}. When {@code status ==
   * AVAILABLE} and {@code storage} is configured, uploads minimal MIDI bytes to {@code
   * playbackDataRef}.
   */
  public AccompanimentPart seed(
      UUID versionId, UUID scorePartId, AvailabilityStatus status, String playbackDataRef) {
    return seed(
        versionId,
        scorePartId,
        status,
        playbackDataRef,
        DEFAULT_PLAYBACK_BYTES,
        DEFAULT_CONTENT_TYPE);
  }

  /**
   * Inserts an accompaniment part with explicit playback bytes uploaded to MinIO when {@code status
   * == AVAILABLE} and {@code storage} is configured.
   */
  public AccompanimentPart seed(
      UUID versionId,
      UUID scorePartId,
      AvailabilityStatus status,
      String playbackDataRef,
      byte[] playbackBytes,
      String contentType) {
    AccompanimentPart part = new AccompanimentPart(versionId, scorePartId, status, playbackDataRef);
    if (status == AvailabilityStatus.AVAILABLE && storage != null) {
      storage.put(playbackDataRef, playbackBytes, contentType);
    }
    return accompanimentParts.saveAndFlush(part);
  }
}
