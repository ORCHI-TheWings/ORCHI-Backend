package com.thewings.orchi.notation.accompaniment;

import com.thewings.orchi.common.error.DomainException;
import com.thewings.orchi.common.error.HttpProblem;
import com.thewings.orchi.common.storage.ObjectStore;
import com.thewings.orchi.common.storage.PresignedDownload;
import com.thewings.orchi.notation.AccompanimentPart;
import com.thewings.orchi.score.access.ScoreAccess;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Read-only accompaniment part operations ({@code /score-versions/{versionId}/accompaniment-parts}
 * and {@code /accompaniment-parts/{accompanimentId}}).
 */
@Service
public class AccompanimentPartService {

  private final AccompanimentPartRepository accompanimentParts;
  private final ScoreAccess scoreAccess;
  private final ObjectStore objectStore;
  private final Duration urlTtl;

  AccompanimentPartService(
      AccompanimentPartRepository accompanimentParts,
      ScoreAccess scoreAccess,
      ObjectStore objectStore,
      @Value("${orchi.storage.url-ttl:10m}") Duration urlTtl) {
    this.accompanimentParts = accompanimentParts;
    this.scoreAccess = scoreAccess;
    this.objectStore = objectStore;
    this.urlTtl = urlTtl;
  }

  /** Lists all accompaniment parts of {@code versionId} ({@code VERSION_VIEWER(v)}). */
  @Transactional(readOnly = true)
  public List<AccompanimentPartResponse> listAccompanimentParts(UUID callerId, UUID versionId) {
    scoreAccess.requireVersionViewer(callerId, versionId);
    return accompanimentParts.findByVersionIdOrderByIdAsc(versionId).stream()
        .map(this::toResponse)
        .toList();
  }

  /** Returns one accompaniment part ({@code VERSION_VIEWER(v)}). */
  @Transactional(readOnly = true)
  public AccompanimentPartResponse getAccompanimentPart(UUID callerId, UUID accompanimentId) {
    AccompanimentPart part =
        accompanimentParts
            .findById(accompanimentId)
            .orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
    scoreAccess.requireVersionViewer(callerId, part.getVersionId());
    return toResponse(part);
  }

  private AccompanimentPartResponse toResponse(AccompanimentPart part) {
    PresignedDownload download =
        part.isAvailable() ? objectStore.presignGet(part.getPlaybackDataRef(), urlTtl) : null;
    return AccompanimentPartResponse.of(part, download);
  }
}
