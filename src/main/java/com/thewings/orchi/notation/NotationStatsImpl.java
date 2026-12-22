package com.thewings.orchi.notation;

import com.thewings.orchi.score.spi.NotationStats;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * JPA-backed {@link NotationStats} implementation used by {@code ScoreVersionReadiness} to compute
 * version readiness and uncertain-element counts.
 */
@Component
@Transactional(readOnly = true)
public class NotationStatsImpl implements NotationStats {

  private final MeasureRepository measures;
  private final MusicElementRepository elements;

  NotationStatsImpl(MeasureRepository measures, MusicElementRepository elements) {
    this.measures = measures;
    this.elements = elements;
  }

  @Override
  public long measureCount(UUID versionId) {
    return measures.countByVersionId(versionId);
  }

  @Override
  public long uncertainCount(UUID versionId) {
    return elements.countByVersionIdAndRecognitionStatus(versionId, RecognitionStatus.UNCERTAIN);
  }
}
